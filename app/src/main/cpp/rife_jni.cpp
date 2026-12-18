#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <mutex>
#include <string>
#include <vector>

#include "gpu.h"
#include "mat.h"
#include "rife.h"

#define LOG_TAG "NekoRife"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
RIFE* g_rife = nullptr;
bool g_gpu_created = false;
int g_gpu_id = 0;

void rgbaToRgb(const uint8_t* rgba, uint8_t* rgb, int pixelCount) {
    for (int i = 0; i < pixelCount; ++i) {
        rgb[i * 3 + 0] = rgba[i * 4 + 0];
        rgb[i * 3 + 1] = rgba[i * 4 + 1];
        rgb[i * 3 + 2] = rgba[i * 4 + 2];
    }
}

void rgbToRgba(const uint8_t* rgb, uint8_t* rgba, int pixelCount) {
    for (int i = 0; i < pixelCount; ++i) {
        rgba[i * 4 + 0] = rgb[i * 3 + 0];
        rgba[i * 4 + 1] = rgb[i * 3 + 1];
        rgba[i * 4 + 2] = rgb[i * 3 + 2];
        rgba[i * 4 + 3] = 255;
    }
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_io_nekoview_player_core_rife_RifeNativeBridge_nativeInit(
        JNIEnv* env,
        jobject /* thiz */,
        jstring modelDirJ) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_rife != nullptr) {
        return 0;
    }

    if (!g_gpu_created) {
        ncnn::create_gpu_instance();
        g_gpu_created = true;
    }

    int gpuCount = ncnn::get_gpu_count();
    if (gpuCount <= 0) {
        LOGE("No Vulkan GPU device found");
        return -1;
    }
    g_gpu_id = ncnn::get_default_gpu_index();

    const char* modelDirChars = env->GetStringUTFChars(modelDirJ, nullptr);
    std::string modelDir(modelDirChars ? modelDirChars : "");
    env->ReleaseStringUTFChars(modelDirJ, modelDirChars);

    // RIFE v4.6: fp16 enabled inside ncnn vulkan, TTA disabled for mobile real-time speed
    RIFE* rife = new RIFE(g_gpu_id, /*tta_mode=*/false, /*tta_temporal_mode=*/false, /*uhd_mode=*/false, /*num_threads=*/2, /*rife_v2=*/false, /*rife_v4=*/true);
    int rc = rife->load(modelDir);
    if (rc != 0) {
        LOGE("RIFE load failed (%d) from %s", rc, modelDir.c_str());
        delete rife;
        return rc;
    }

    g_rife = rife;
    LOGI("RIFE v4.6 initialized on GPU #%d (%s)", g_gpu_id, ncnn::get_gpu_info(g_gpu_id).device_name());
    return 0;
}

JNIEXPORT jstring JNICALL
Java_io_nekoview_player_core_rife_RifeNativeBridge_nativeGetGpuName(
        JNIEnv* env,
        jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_gpu_created || ncnn::get_gpu_count() <= 0) {
        return env->NewStringUTF("Vulkan GPU 未就绪");
    }
    return env->NewStringUTF(ncnn::get_gpu_info(g_gpu_id).device_name());
}

JNIEXPORT jdouble JNICALL
Java_io_nekoview_player_core_rife_RifeNativeBridge_nativeInterpolateRgba(
        JNIEnv* env,
        jobject /* thiz */,
        jbyteArray in0RgbaJ,
        jbyteArray in1RgbaJ,
        jint width,
        jint height,
        jfloat timestep,
        jbyteArray outRgbaJ) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_rife == nullptr || width <= 0 || height <= 0) {
        return -1.0;
    }

    const int pixelCount = width * height;
    const int rgbaBytes = pixelCount * 4;
    if (env->GetArrayLength(in0RgbaJ) < rgbaBytes ||
        env->GetArrayLength(in1RgbaJ) < rgbaBytes ||
        env->GetArrayLength(outRgbaJ) < rgbaBytes) {
        return -2.0;
    }

    jbyte* p0 = env->GetByteArrayElements(in0RgbaJ, nullptr);
    jbyte* p1 = env->GetByteArrayElements(in1RgbaJ, nullptr);
    jbyte* po = env->GetByteArrayElements(outRgbaJ, nullptr);

    std::vector<uint8_t> rgb0(pixelCount * 3);
    std::vector<uint8_t> rgb1(pixelCount * 3);
    std::vector<uint8_t> rgbOut(pixelCount * 3);

    rgbaToRgb(reinterpret_cast<const uint8_t*>(p0), rgb0.data(), pixelCount);
    rgbaToRgb(reinterpret_cast<const uint8_t*>(p1), rgb1.data(), pixelCount);

    ncnn::Mat in0(width, height, rgb0.data(), static_cast<size_t>(3), 3);
    ncnn::Mat in1(width, height, rgb1.data(), static_cast<size_t>(3), 3);
    ncnn::Mat out(width, height, rgbOut.data(), static_cast<size_t>(3), 3);

    auto t0 = std::chrono::steady_clock::now();
    int rc = g_rife->process_v4(in0, in1, timestep, out);
    auto t1 = std::chrono::steady_clock::now();

    double elapsedMs = -3.0;
    if (rc == 0) {
        rgbToRgba(rgbOut.data(), reinterpret_cast<uint8_t*>(po), pixelCount);
        elapsedMs = std::chrono::duration<double, std::milli>(t1 - t0).count();
    }

    env->ReleaseByteArrayElements(in0RgbaJ, p0, JNI_ABORT);
    env->ReleaseByteArrayElements(in1RgbaJ, p1, JNI_ABORT);
    env->ReleaseByteArrayElements(outRgbaJ, po, 0);
    return elapsedMs;
}

JNIEXPORT jdoubleArray JNICALL
Java_io_nekoview_player_core_rife_RifeNativeBridge_nativeBenchmark(
        JNIEnv* env,
        jobject /* thiz */,
        jint width,
        jint height,
        jint frames) {
    std::lock_guard<std::mutex> lock(g_mutex);
    jdoubleArray res = env->NewDoubleArray(4);
    double zeros[4] = {-1.0, -1.0, -1.0, -1.0};
    if (g_rife == nullptr || width <= 0 || height <= 0 || frames <= 0) {
        env->SetDoubleArrayRegion(res, 0, 4, zeros);
        return res;
    }

    const int pixelCount = width * height;
    std::vector<uint8_t> rgb0(pixelCount * 3, 64);
    std::vector<uint8_t> rgb1(pixelCount * 3, 128);
    std::vector<uint8_t> rgbOut(pixelCount * 3, 0);

    // Draw simple moving vertical bar so optical flow actually runs non-trivial motion
    for (int y = 0; y < height; ++y) {
        for (int x = width / 4; x < width / 4 + 40 && x < width; ++x) {
            int idx = (y * width + x) * 3;
            rgb0[idx] = 240; rgb0[idx + 1] = 220; rgb0[idx + 2] = 100;
            int idx1 = (y * width + std::min(x + 12, width - 1)) * 3;
            rgb1[idx1] = 240; rgb1[idx1 + 1] = 220; rgb1[idx1 + 2] = 100;
        }
    }

    ncnn::Mat in0(width, height, rgb0.data(), static_cast<size_t>(3), 3);
    ncnn::Mat in1(width, height, rgb1.data(), static_cast<size_t>(3), 3);
    ncnn::Mat out(width, height, rgbOut.data(), static_cast<size_t>(3), 3);

    // Warm up GPU pipelines (compile Vulkan compute shaders)
    for (int i = 0; i < 2; ++i) {
        g_rife->process_v4(in0, in1, 0.5f, out);
    }

    std::vector<double> samples;
    samples.reserve(frames);
    for (int i = 0; i < frames; ++i) {
        auto t0 = std::chrono::steady_clock::now();
        int rc = g_rife->process_v4(in0, in1, 0.5f, out);
        auto t1 = std::chrono::steady_clock::now();
        if (rc != 0) {
            env->SetDoubleArrayRegion(res, 0, 4, zeros);
            return res;
        }
        samples.push_back(std::chrono::duration<double, std::milli>(t1 - t0).count());
    }

    std::sort(samples.begin(), samples.end());
    double sum = 0.0;
    for (double v : samples) sum += v;
    double avg = sum / samples.size();
    size_t p95Idx = std::min(samples.size() - 1, static_cast<size_t>(std::ceil(samples.size() * 0.95) - 1));
    double stats[4] = {avg, samples[p95Idx], samples.front(), samples.back()};
    env->SetDoubleArrayRegion(res, 0, 4, stats);
    return res;
}

JNIEXPORT void JNICALL
Java_io_nekoview_player_core_rife_RifeNativeBridge_nativeRelease(
        JNIEnv* /* env */,
        jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_rife != nullptr) {
        delete g_rife;
        g_rife = nullptr;
    }
}

} // extern "C"
