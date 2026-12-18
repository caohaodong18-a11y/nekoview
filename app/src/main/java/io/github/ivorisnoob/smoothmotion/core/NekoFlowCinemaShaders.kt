package io.github.ivorisnoob.smoothmotion.core

/**
 * NekoFlow v2.0 (Phase P0) — Live-Action Cinema Anti-Jelly GLSL ES 3.10 Shader Suite.
 *
 * Implements:
 * 1) Endpoint-guided dense flow reconstruction (320x180) with motion-layer gating
 * 2) Directional endpoint coverage splatting (Prev->Cur, Cur->Prev)
 * 3) True warped Forward-Backward consistency (F(p) + B(p + F(p)))
 * 4) Intermediate-time bidirectional projection with atomicMax collision resolution
 * 5) 4-state visibility resolve (BOTH / PREV_ONLY / CUR_ONLY / INVALID)
 * 6) Adaptive edge-aware 4-candidate soft-winner RENDER with 2-tap coherent fast path
 */
internal object NekoFlowCinemaShaders {

    private const val HEADER = "#version 310 es\n"
    private const val COMPUTE_PREC = """
precision highp float;
precision highp int;
precision highp sampler2D;
precision highp image2D;
"""
    private const val FRAG_PREC = """
precision highp float;
precision highp int;
precision highp sampler2D;
"""

    /**
     * Pass 1 (once per pair, run for F and B):
     * Reconstructs endpoint-aligned 320x180 dense flow from the 80x45 block field using
     * appearance-guided weights + motion-layer gating so foreground and background vectors
     * never bleed across object boundaries before FB validation.
     *
     * Output (rgba16f): xy = L0 displacement, z = block support [0..1], w = endpoint luma [0..1].
     */
    const val DENSE_RECON = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uSvpField;   // rgba32f (vx, vy, sadScore, blockMeanLuma255)
uniform sampler2D uOwnPyramid; // rg8 (luma, normalizedLuma) at L0
uniform ivec2 uDenseSize;
uniform ivec2 uGridSize;
uniform vec2 uLevel0Px;
uniform float uBlock;
layout(rgba16f, binding = 0) writeonly uniform highp image2D uOut;

void main() {
  ivec2 p = ivec2(gl_GlobalInvocationID.xy);
  if (p.x >= uDenseSize.x || p.y >= uDenseSize.y) return;

  vec2 uv = (vec2(p) + 0.5) / vec2(uDenseSize);
  float pixelY = textureLod(uOwnPyramid, uv, 0.0).r;

  // Map dense pixel center to block grid coordinates
  vec2 g = (uv * uLevel0Px - uBlock * 0.5) / uBlock;
  ivec2 b = ivec2(floor(g));
  vec2 f = clamp(g - vec2(b), 0.0, 1.0);

  vec2 candV[4];
  float candW[4];
  float candSup[4];
  float bestW = -1.0;
  vec2 bestV = vec2(0.0);

  for (int i = 0; i < 4; i++) {
    ivec2 off = ivec2(i & 1, i >> 1);
    ivec2 cell = clamp(b + off, ivec2(0), uGridSize - 1);
    vec4 rec = texelFetch(uSvpField, cell, 0);
    float blockY = rec.w / 255.0;
    // Convert 8-bit 8x8 block SAD score into [0..1] support confidence (tolerant of live-action film grain)
    float meanErr = rec.z / (uBlock * uBlock * 255.0);
    float sup = mix(1.0, 0.30, smoothstep(0.06, 0.35, meanErr));
    float sp = ((off.x == 0) ? (1.0 - f.x) : f.x) * ((off.y == 0) ? (1.0 - f.y) : f.y);
    float w = sp * (0.15 + 0.85 * sup) * exp2(-16.0 * abs(pixelY - blockY));
    candV[i] = rec.xy;
    candW[i] = w;
    candSup[i] = sup;
    if (w > bestW) {
      bestW = w;
      bestV = rec.xy;
    }
  }

  vec2 sumV = vec2(0.0);
  float sumW = 0.0;
  float sumSup = 0.0;
  for (int i = 0; i < 4; i++) {
    vec2 dv = candV[i] - bestV;
    float gate = 1.0 - smoothstep(0.75 * 0.75, 2.0 * 2.0, dot(dv, dv));
    float gw = candW[i] * gate;
    sumV += gw * candV[i];
    sumSup += gw * candSup[i];
    sumW += gw;
  }

  vec2 denseV = sumW > 1e-6 ? (sumV / sumW) : bestV;
  float denseSup = sumW > 1e-6 ? (sumSup / sumW) : 0.0;
  imageStore(uOut, p, vec4(denseV, clamp(denseSup, 0.0, 1.0), pixelY));
}
"""

    /**
     * Clears a uint SSBO of length uCount to 0.
     */
    const val CLEAR_U32 = HEADER + COMPUTE_PREC + """
layout(local_size_x = 64) in;
uniform int uCount;
layout(std430, binding = 1) writeonly buffer Buf {
  uint data[];
};
void main() {
  int i = int(gl_GlobalInvocationID.x);
  if (i < uCount) data[i] = 0u;
}
"""

    /**
     * Pass 2 (once per pair, run for plane 0: Prev->Cur and plane 1: Cur->Prev):
     * Bilinearly splats unit mass along dense flow into endpoint coverage SSBO.
     * Low incoming coverage in Prev = disappearing (Prev-only); low in Cur = newly revealed (Cur-only).
     */
    const val ENDPOINT_COVER_SPLAT = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uDenseFlow;
uniform ivec2 uDenseSize;
uniform vec2 uLevel0Px;
uniform int uPlaneOffset;
layout(std430, binding = 1) buffer Cover {
  uint cover[];
};

void splatAt(ivec2 q, float w) {
  if (q.x >= 0 && q.y >= 0 && q.x < uDenseSize.x && q.y < uDenseSize.y) {
    uint mass = uint(w * 1024.0 + 0.5);
    if (mass > 0u) {
      atomicAdd(cover[uPlaneOffset + q.y * uDenseSize.x + q.x], mass);
    }
  }
}

void main() {
  ivec2 p = ivec2(gl_GlobalInvocationID.xy);
  if (p.x >= uDenseSize.x || p.y >= uDenseSize.y) return;
  vec2 v = texelFetch(uDenseFlow, p, 0).xy;
  vec2 dst = vec2(p) + v * (vec2(uDenseSize) / uLevel0Px);
  ivec2 b = ivec2(floor(dst));
  vec2 f = dst - vec2(b);
  splatAt(b + ivec2(0, 0), (1.0 - f.x) * (1.0 - f.y));
  splatAt(b + ivec2(1, 0), f.x * (1.0 - f.y));
  splatAt(b + ivec2(0, 1), (1.0 - f.x) * f.y);
  splatAt(b + ivec2(1, 1), f.x * f.y);
}
"""

    /**
     * Pass 3 (once per pair, run for F against B and B against F):
     * Evaluates true warped Forward-Backward consistency F(p) + B(p + F(p)) using
     * UnFlow's adaptive threshold, paired with endpoint coverage hole score.
     *
     * Output (rgba16f): r = fbTrust [0..1], g = holeScore [0..1], b = support, a = 1.
     */
    const val WARPED_FB = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uOwnFlow;
uniform sampler2D uOppFlow;
uniform ivec2 uDenseSize;
uniform vec2 uLevel0Px;
uniform int uCoverOffset;
layout(std430, binding = 1) readonly buffer Cover {
  uint cover[];
};
layout(rgba16f, binding = 0) writeonly uniform highp image2D uOut;

void main() {
  ivec2 p = ivec2(gl_GlobalInvocationID.xy);
  if (p.x >= uDenseSize.x || p.y >= uDenseSize.y) return;

  vec4 own = texelFetch(uOwnFlow, p, 0);
  vec2 v = own.xy;
  vec2 uv = (vec2(p) + 0.5) / vec2(uDenseSize);
  vec2 target = uv + v / uLevel0Px;

  float fbTrust = 0.0;
  if (all(greaterThanEqual(target, vec2(0.0))) && all(lessThanEqual(target, vec2(1.0)))) {
    // Nearest-texel opposite lookup avoids bleeding across motion discontinuities
    ivec2 oppCell = clamp(ivec2(floor(target * vec2(uDenseSize))), ivec2(0), uDenseSize - 1);
    vec2 r = texelFetch(uOppFlow, oppCell, 0).xy;
    vec2 residual = v + r;
    float err2 = dot(residual, residual);
    float threshold = min(0.01 * (dot(v, v) + dot(r, r)) + 0.75, 9.0);
    fbTrust = 1.0 - smoothstep(threshold, threshold * 3.0, err2);
  }

  float cov = float(cover[uCoverOffset + p.y * uDenseSize.x + p.x]) / 1024.0;
  float hole = 1.0 - smoothstep(0.20, 0.75, cov);
  imageStore(uOut, p, vec4(fbTrust, hole, own.z, 1.0));
}
"""

    /**
     * Pass 4 (per synthesized frame, run for plane 0: Prev->t and plane 1: Cur->t):
     * Projects source motion cells into intermediate time t and resolves collisions via
     * atomicMax((priority16 << 16) | sourceId16).
     */
    const val PROJECT_SPLAT = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uDenseFlow;
uniform sampler2D uFbTrust;
uniform ivec2 uDenseSize;
uniform vec2 uLevel0Px;
uniform float uShiftScale; // +uTime for Prev, +(1-uTime) for Cur
uniform int uOwnerOffset;
layout(std430, binding = 0) readonly buffer State {
  int sceneClass;
  int show;
  int algorithm;
  int phase;
};
layout(std430, binding = 1) buffer Owners {
  uint owners[];
};

void splatOwner(ivec2 q, float weightedScore, uint sourceId) {
  if (q.x >= 0 && q.y >= 0 && q.x < uDenseSize.x && q.y < uDenseSize.y) {
    uint prio = uint(clamp(weightedScore, 0.0, 1.0) * 65535.0);
    if (prio > 0u) {
      uint key = (prio << 16u) | (sourceId & 0xFFFFu);
      atomicMax(owners[uOwnerOffset + q.y * uDenseSize.x + q.x], key);
    }
  }
}

void main() {
  ivec2 p = ivec2(gl_GlobalInvocationID.xy);
  if (p.x >= uDenseSize.x || p.y >= uDenseSize.y || show != 0) return;

  vec4 flow = texelFetch(uDenseFlow, p, 0);
  vec4 trust = texelFetch(uFbTrust, p, 0);
  float score = flow.z * max(trust.r, 0.65 * trust.g);
  if (score <= 0.01) return;

  uint sourceId = uint(p.y * uDenseSize.x + p.x);
  vec2 dst = vec2(p) + flow.xy * uShiftScale * (vec2(uDenseSize) / uLevel0Px);
  ivec2 center = ivec2(floor(dst + 0.5));

  // Center-first + 4-neighbor hole-filling splat prevents forward-warp cracks on fast camera pans
  splatOwner(center, score, sourceId);
  splatOwner(center + ivec2(1, 0), score * 0.72, sourceId);
  splatOwner(center + ivec2(-1, 0), score * 0.72, sourceId);
  splatOwner(center + ivec2(0, 1), score * 0.72, sourceId);
  splatOwner(center + ivec2(0, -1), score * 0.72, sourceId);
}
"""

    /**
     * Pass 5 (per synthesized frame, 320x180):
     * Fetches winning Prev and Cur source owners and executes the 4-state visibility resolve:
     * BOTH / PREV_ONLY / CUR_ONLY / INVALID.
     *
     * Writes:
     * - uTrajectory (rgba16f): rg = forward-oriented L0 displacement d,
     *                          b  = guidePrev luma (-1 if occluded/invalid),
     *                          a  = guideCur  luma (-1 if occluded/invalid).
     * - uConfidence (rgba16f): r  = confidence [0..1].
     */
    const val VISIBILITY_RESOLVE = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uDenseF;
uniform sampler2D uDenseB;
uniform sampler2D uFbF;
uniform sampler2D uFbB;
uniform sampler2D uPrevL0;
uniform sampler2D uCurL0;
uniform ivec2 uDenseSize;
uniform vec2 uLevel0Px;
uniform float uTime;
layout(std430, binding = 0) readonly buffer State {
  int sceneClass;
  int show;
  int algorithm;
  int phase;
};
layout(std430, binding = 1) readonly buffer Owners {
  uint owners[];
};
layout(rgba16f, binding = 0) writeonly uniform highp image2D uTrajectory;
layout(rgba16f, binding = 1) writeonly uniform highp image2D uConfidence;

const int BOTH      = 0;
const int PREV_ONLY = 1;
const int CUR_ONLY  = 2;
const int INVALID   = 3;

void main() {
  ivec2 c = ivec2(gl_GlobalInvocationID.xy);
  if (c.x >= uDenseSize.x || c.y >= uDenseSize.y || show != 0) return;

  int planeStride = uDenseSize.x * uDenseSize.y;
  int idx = c.y * uDenseSize.x + c.x;
  uint keyP = owners[idx];
  uint keyC = owners[planeStride + idx];

  float sP = 0.0;
  float sC = 0.0;
  vec2 dP = vec2(0.0);
  vec2 dC = vec2(0.0);
  float fbP = 0.0;
  float fbC = 0.0;
  float holeP = 0.0;
  float holeC = 0.0;

  if (keyP != 0u) {
    int idP = int(keyP & 0xFFFFu);
    ivec2 coordP = ivec2(idP % uDenseSize.x, idP / uDenseSize.x);
    vec4 recP = texelFetch(uDenseF, coordP, 0);
    dP = recP.xy;
    // Read unattenuated source confidence (not the splat-weighted priority key!)
    sP = recP.z;
    vec4 tP = texelFetch(uFbF, coordP, 0);
    fbP = tP.r;
    holeP = tP.g;
  }
  if (keyC != 0u) {
    int idC = int(keyC & 0xFFFFu);
    ivec2 coordC = ivec2(idC % uDenseSize.x, idC / uDenseSize.x);
    vec4 recC = texelFetch(uDenseB, coordC, 0);
    // Flip backward Cur->Prev vector into forward-oriented convention
    dC = -recC.xy;
    sC = recC.z;
    vec4 tC = texelFetch(uFbB, coordC, 0);
    fbC = tC.r;
    holeC = tC.g;
  }

  bool hasP = keyP != 0u && sP > 0.20;
  bool hasC = keyC != 0u && sC > 0.20;
  vec2 delta = dP - dC;
  bool compatible = dot(delta, delta) < 2.25 * 2.25;
  bool matchedP = hasP && fbP > 0.45;
  bool matchedC = hasC && fbC > 0.45;

  int vis = INVALID;
  if (matchedP && matchedC && compatible) {
    vis = BOTH;
  } else if (matchedP && !matchedC) {
    vis = PREV_ONLY;
  } else if (matchedC && !matchedP) {
    vis = CUR_ONLY;
  } else if (hasP && holeP > 0.50 && !(hasC && holeC > 0.50)) {
    vis = PREV_ONLY;
  } else if (hasC && holeC > 0.50 && !(hasP && holeP > 0.50)) {
    vis = CUR_ONLY;
  } else if (hasP && hasC && compatible) {
    vis = BOTH;
  } else if (hasP && sP >= sC) {
    vis = PREV_ONLY;
  } else if (hasC) {
    vis = CUR_ONLY;
  }

  vec2 uv = (vec2(c) + 0.5) / vec2(uDenseSize);
  vec2 d = vec2(0.0);
  float guidePrev = -1.0;
  float guideCur = -1.0;
  float conf = 0.0;

  if (vis == BOTH) {
    d = (sP * dP + sC * dC) / max(sP + sC, 1e-5);
    vec2 duv = d / uLevel0Px;
    guidePrev = textureLod(uPrevL0, clamp(uv - uTime * duv, 0.0, 1.0), 0.0).r;
    guideCur = textureLod(uCurL0, clamp(uv + (1.0 - uTime) * duv, 0.0, 1.0), 0.0).r;
    conf = clamp(0.5 * (sP + sC), 0.0, 1.0);
  } else if (vis == PREV_ONLY) {
    d = dP;
    vec2 duv = d / uLevel0Px;
    guidePrev = textureLod(uPrevL0, clamp(uv - uTime * duv, 0.0, 1.0), 0.0).r;
    conf = clamp(sP, 0.0, 1.0);
  } else if (vis == CUR_ONLY) {
    d = dC;
    vec2 duv = d / uLevel0Px;
    guideCur = textureLod(uCurL0, clamp(uv + (1.0 - uTime) * duv, 0.0, 1.0), 0.0).r;
    conf = clamp(sC, 0.0, 1.0);
  }

  imageStore(uTrajectory, c, vec4(d, guidePrev, guideCur));
  imageStore(uConfidence, c, vec4(conf, 0.0, 0.0, 1.0));
}
"""

    /**
     * Pass 6 (per synthesized frame, full output resolution):
     * Adaptive edge-aware 4-candidate soft-winner reconstruction with a 2-tap coherent fast path.
     * Eliminates face/shoulder halos caused by bilinearly blending foreground and background vectors.
     */
    const val CINEMA_RENDER = HEADER + FRAG_PREC + """
uniform sampler2D uPrev;
uniform sampler2D uCur;
uniform sampler2D uTrajectory;
uniform sampler2D uConfidence;
uniform sampler2D uState;
uniform vec2 uLevel0Px;
in vec2 vTexCoord;
out vec4 outColor;

float luma(vec3 c) {
  return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

bool insideUV(vec2 p) {
  return all(greaterThanEqual(p, vec2(0.0))) && all(lessThanEqual(p, vec2(1.0)));
}

float sqrLen(vec2 v) {
  return dot(v, v);
}

struct Candidate {
  vec3 color;
  float weight;
};

Candidate evaluateCandidate(vec2 x, vec4 h, float conf, float spatial, float t) {
  vec2 duv = h.xy / uLevel0Px;
  vec2 p = x - t * duv;
  vec2 q = x + (1.0 - t) * duv;

  bool validP = h.z >= 0.0 && insideUV(p);
  bool validC = h.w >= 0.0 && insideUV(q);

  Candidate res;
  res.color = vec3(0.0);
  res.weight = 0.0;
  if (!validP && !validC) return res;

  vec3 P = validP ? textureLod(uPrev, p, 0.0).rgb : vec3(0.0);
  vec3 C = validC ? textureLod(uCur, q, 0.0).rgb : vec3(0.0);

  float yp = validP ? luma(P) : 0.0;
  float yc = validC ? luma(C) : 0.0;
  float vp = validP ? 1.0 : 0.0;
  float vc = validC ? 1.0 : 0.0;

  // Candidate-to-guide edge agreement + bidirectional photometric agreement (with film-grain floor)
  float edge = (vp * abs(yp - h.z) + vc * abs(yc - h.w)) / max(vp + vc, 1.0);
  float photo = vp * vc * abs(yp - yc);
  edge = max(edge - 0.018, 0.0);
  photo = max(photo - 0.025, 0.0);

  float rangeW = exp2(-min(edge, 0.25) * 18.0 - min(photo, 0.25) * 12.0);
  res.color = (validP && validC) ? mix(P, C, t) : (validP ? P : C);
  res.weight = spatial * conf * rangeW;
  return res;
}

void main() {
  vec4 st = texelFetch(uState, ivec2(0), 0);
  if (st.b > 1.5) {
    outColor = textureLod(uCur, vTexCoord, 0.0);
    return;
  }
  if (st.b > 0.5) {
    outColor = textureLod(uPrev, vTexCoord, 0.0);
    return;
  }

  float t = st.r;
  ivec2 gridI = textureSize(uTrajectory, 0);
  vec2 g = vTexCoord * vec2(gridI) - 0.5;
  ivec2 b = ivec2(floor(g));
  vec2 f = clamp(g - vec2(b), 0.0, 1.0);

  ivec2 c00 = clamp(b + ivec2(0, 0), ivec2(0), gridI - 1);
  ivec2 c10 = clamp(b + ivec2(1, 0), ivec2(0), gridI - 1);
  ivec2 c01 = clamp(b + ivec2(0, 1), ivec2(0), gridI - 1);
  ivec2 c11 = clamp(b + ivec2(1, 1), ivec2(0), gridI - 1);

  vec4 h00 = texelFetch(uTrajectory, c00, 0);
  vec4 h10 = texelFetch(uTrajectory, c10, 0);
  vec4 h01 = texelFetch(uTrajectory, c01, 0);
  vec4 h11 = texelFetch(uTrajectory, c11, 0);

  float k00 = texelFetch(uConfidence, c00, 0).r;
  float k10 = texelFetch(uConfidence, c10, 0).r;
  float k01 = texelFetch(uConfidence, c01, 0).r;
  float k11 = texelFetch(uConfidence, c11, 0).r;

  // Coherent-motion 2-tap fast path (Adreno bandwidth saver on ~85% of pixels)
  float spread = max(
    max(sqrLen(h00.xy - h10.xy), sqrLen(h00.xy - h01.xy)),
    sqrLen(h00.xy - h11.xy)
  );
  bool allBothValid = h00.z >= 0.0 && h00.w >= 0.0 &&
                      h10.z >= 0.0 && h10.w >= 0.0 &&
                      h01.z >= 0.0 && h01.w >= 0.0 &&
                      h11.z >= 0.0 && h11.w >= 0.0;
  float minConf = min(min(k00, k10), min(k01, k11));

  if (spread < 0.25 && allBothValid && minConf > 0.70) {
    vec2 d = mix(mix(h00.xy, h10.xy, f.x), mix(h01.xy, h11.xy, f.x), f.y);
    vec2 dv = d / uLevel0Px;
    vec2 p = vTexCoord - t * dv;
    vec2 q = vTexCoord + (1.0 - t) * dv;
    if (insideUV(p) && insideUV(q)) {
      vec3 fastCol = mix(textureLod(uPrev, p, 0.0).rgb, textureLod(uCur, q, 0.0).rgb, t);
      outColor = vec4(clamp(fastCol, 0.0, 1.0), 1.0);
      return;
    }
  }

  // Edge-aware 4-candidate soft-winner reconstruction at motion discontinuities
  Candidate a = evaluateCandidate(vTexCoord, h00, k00, (1.0 - f.x) * (1.0 - f.y), t);
  Candidate c = evaluateCandidate(vTexCoord, h10, k10, f.x * (1.0 - f.y), t);
  Candidate d = evaluateCandidate(vTexCoord, h01, k01, (1.0 - f.x) * f.y, t);
  Candidate e = evaluateCandidate(vTexCoord, h11, k11, f.x * f.y, t);

  vec4 w = vec4(a.weight, c.weight, d.weight, e.weight);
  float best = max(max(w.x, w.y), max(w.z, w.w));
  if (best < 0.003) {
    vec3 safe = t < 0.5 ? textureLod(uPrev, vTexCoord, 0.0).rgb : textureLod(uCur, vTexCoord, 0.0).rgb;
    outColor = vec4(safe, 1.0);
    return;
  }

  w *= smoothstep(vec4(0.35 * best), vec4(0.90 * best), w);
  w /= max(dot(w, vec4(1.0)), 1e-6);
  vec3 outRgb = a.color * w.x + c.color * w.y + d.color * w.z + e.color * w.w;
  outColor = vec4(clamp(outRgb, 0.0, 1.0), 1.0);
}
"""
}
