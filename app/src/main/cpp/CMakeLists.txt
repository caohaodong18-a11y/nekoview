cmake_minimum_required(VERSION 3.22.1)
project(neko_rife LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Enforce 16KB ELF segment alignment for Android 15+/17
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

set(RIFE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/rife")
set(NCNN_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/ncnn-android-vulkan/${ANDROID_ABI}")
set(ncnn_DIR "${NCNN_ROOT}/lib/cmake/ncnn")

find_package(ncnn REQUIRED)
find_package(Vulkan REQUIRED)
find_library(LOG_LIB log)
find_library(ANDROID_LIB android)

# Generate SPIR-V hex headers from nihui/rife-ncnn-vulkan *.comp shaders
macro(rife_add_shader SHADER_SRC)
    get_filename_component(SHADER_SRC_NAME_WE ${SHADER_SRC} NAME_WE)
    set(SHADER_COMP_HEADER ${CMAKE_CURRENT_BINARY_DIR}/${SHADER_SRC_NAME_WE}.comp.hex.h)

    add_custom_command(
        OUTPUT ${SHADER_COMP_HEADER}
        COMMAND ${CMAKE_COMMAND}
            -DSHADER_SRC=${RIFE_DIR}/${SHADER_SRC}
            -DSHADER_COMP_HEADER=${SHADER_COMP_HEADER}
            -P "${RIFE_DIR}/generate_shader_comp_header.cmake"
        DEPENDS "${RIFE_DIR}/${SHADER_SRC}"
        COMMENT "Preprocessing RIFE shader ${SHADER_SRC_NAME_WE}.comp"
        VERBATIM
    )
    set_source_files_properties(${SHADER_COMP_HEADER} PROPERTIES GENERATED TRUE)
    list(APPEND RIFE_SHADER_HEADERS ${SHADER_COMP_HEADER})
endmacro()

rife_add_shader(rife_preproc.comp)
rife_add_shader(rife_postproc.comp)
rife_add_shader(rife_preproc_tta.comp)
rife_add_shader(rife_postproc_tta.comp)
rife_add_shader(rife_flow_tta_avg.comp)
rife_add_shader(rife_v2_flow_tta_avg.comp)
rife_add_shader(rife_v4_flow_tta_avg.comp)
rife_add_shader(rife_flow_tta_temporal_avg.comp)
rife_add_shader(rife_v2_flow_tta_temporal_avg.comp)
rife_add_shader(rife_v4_flow_tta_temporal_avg.comp)
rife_add_shader(rife_out_tta_temporal_avg.comp)
rife_add_shader(rife_v4_timestep.comp)
rife_add_shader(rife_v4_timestep_tta.comp)
rife_add_shader(warp.comp)
rife_add_shader(warp_pack4.comp)
rife_add_shader(warp_pack8.comp)

add_custom_target(neko_rife_shaders DEPENDS ${RIFE_SHADER_HEADERS})

add_library(neko_rife SHARED
    rife_jni.cpp
    "${RIFE_DIR}/rife.cpp"
    "${RIFE_DIR}/warp.cpp"
)

add_dependencies(neko_rife neko_rife_shaders)

target_include_directories(neko_rife PRIVATE
    "${CMAKE_CURRENT_BINARY_DIR}"
    "${RIFE_DIR}"
)

target_link_libraries(neko_rife
    ncnn
    ${Vulkan_LIBRARY}
    ${LOG_LIB}
    ${ANDROID_LIB}
)
