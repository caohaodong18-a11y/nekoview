package io.github.ivorisnoob.smoothmotion.core

/**
 * NekoFlow v2.0.1 — Audited Live-Action Cinema Anti-Jelly GLSL ES 3.10 Shader Suite.
 *
 * Incorporates all P0 & P1 deterministic fixes:
 * - Unified GPU State SSBO effective phase across PROJECT_SPLAT, VISIBILITY_RESOLVE, and CINEMA_RENDER
 * - True 4-tap sub-pixel bilinear projection with reliable-layer priority bit (no 5-tap 0.72 dilation)
 * - Preserved owner projection score + strict 4-state visibility resolve (no forced fallback on bad vectors)
 * - Geometric + photometric warped FB consistency (eliminates false zero-vector full score)
 * - Motion-layer gating (`layerGate`) + fast-path photometric guard + unified BT.601 luma in CINEMA_RENDER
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
     * Endpoint-guided 320x180 dense flow reconstruction with motion-layer gating.
     * Output (rgba16f): xy = L0 displacement, z = block support [0.04..1], w = endpoint luma [0..1].
     */
    const val DENSE_RECON = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uSvpField;   // rgba32f (vx, vy, sadScore, blockMeanLuma255)
uniform sampler2D uOwnPyramid; // rgba8 (filteredLuma, normLuma, gx, gy) at L0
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
    float meanErr = rec.z / (uBlock * uBlock * 255.0);
    float sup = clamp(1.0 - smoothstep(0.035, 0.18, meanErr), 0.04, 1.0);
    float sp = ((off.x == 0) ? (1.0 - f.x) : f.x) * ((off.y == 0) ? (1.0 - f.y) : f.y);
    float appearance = exp2(-14.0 * abs(pixelY - blockY));
    float w = sp * (0.05 + 0.95 * sup) * appearance;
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
  float denseSup = sumW > 1e-6 ? (sumSup / sumW) : 0.04;
  imageStore(uOut, p, vec4(denseV, clamp(denseSup, 0.0, 1.0), pixelY));
}
"""

    /** Clears a uint SSBO of length uCount to 0. */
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
     * Pass 2 (once per pair): Bilinearly splats unit mass along dense flow into endpoint coverage SSBO.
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
     * Pass 3 (once per pair):
     * True warped Forward-Backward geometric consistency multiplied by cross-frame photometric
     * consistency (stops false zero vectors from receiving a 1.0 score).
     * Output (rgba16f): r = trust (geo*photo), g = holeScore, b = support, a = geometricFB.
     */
    const val WARPED_FB = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uOwnFlow;
uniform sampler2D uOppFlow;
uniform sampler2D uOppLuma;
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

  float geometric = 0.0;
  float photo = 0.0;
  bool valid = all(greaterThanEqual(target, vec2(0.0))) && all(lessThanEqual(target, vec2(1.0)));

  if (valid) {
    ivec2 q = clamp(ivec2(floor(target * vec2(uDenseSize))), ivec2(0), uDenseSize - 1);
    vec2 r = texelFetch(uOppFlow, q, 0).xy;
    vec2 residual = v + r;
    float err2 = dot(residual, residual);
    float limit = min(0.01 * (dot(v, v) + dot(r, r)) + 0.75, 9.0);
    geometric = 1.0 - smoothstep(limit, limit * 3.0, err2);

    float otherY = textureLod(uOppLuma, target, 0.0).r;
    float diff = abs(own.w - otherY);
    photo = 1.0 - smoothstep(0.045, 0.15, diff);
  }

  float cov = float(cover[uCoverOffset + p.y * uDenseSize.x + p.x]) / 1024.0;
  float hole = 1.0 - smoothstep(0.20, 0.75, cov);
  float trust = geometric * photo;
  imageStore(uOut, p, vec4(trust, hole, own.z, geometric));
}
"""

    /**
     * Pass 4 (per synthesized frame):
     * True 4-tap sub-pixel bilinear projection using GPU State SSBO's exact effective phase.
     * Key layout: bit 31 = reliable layer flag, bits 30..16 = 15-bit score, bits 15..0 = sourceId.
     */
    const val PROJECT_SPLAT = HEADER + COMPUTE_PREC + """
layout(local_size_x = 8, local_size_y = 8) in;
uniform sampler2D uDenseFlow;
uniform sampler2D uFbTrust;
uniform ivec2 uDenseSize;
uniform vec2 uLevel0Px;
uniform int uFromCur;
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

void splatOwner(ivec2 q, float footprint, float quality, bool reliable, uint sourceId) {
  if (q.x < 0 || q.y < 0 || q.x >= uDenseSize.x || q.y >= uDenseSize.y) return;
  if (footprint < 0.08) return;
  float score = quality * footprint;
  if (score < 0.035) return;

  bool strong = reliable && footprint >= 0.35;
  uint priority = uint(clamp(score, 0.0, 1.0) * 32767.0 + 0.5);
  if (priority == 0u) return;

  uint key = (strong ? 0x80000000u : 0u)
           | (priority << 16u)
           | (sourceId & 0xFFFFu);
  atomicMax(owners[uOwnerOffset + q.y * uDenseSize.x + q.x], key);
}

void main() {
  ivec2 p = ivec2(gl_GlobalInvocationID.xy);
  if (p.x >= uDenseSize.x || p.y >= uDenseSize.y || show != 0) return;

  vec4 flow = texelFetch(uDenseFlow, p, 0);
  vec4 trust = texelFetch(uFbTrust, p, 0);

  float t = clamp(float(phase) / 256.0, 0.0, 1.0);
  float shift = uFromCur == 1 ? (1.0 - t) : t;

  float support = clamp(flow.z, 0.0, 1.0);
  float fb = clamp(trust.r, 0.0, 1.0);
  float hole = clamp(trust.g, 0.0, 1.0);
  if (support < 0.12) return;

  bool reliable = fb >= 0.55 && support >= 0.42;
  if (!reliable && fb < 0.20 && hole < 0.45) return;

  float quality = support * max(fb, 0.55 * hole);
  vec2 dst = vec2(p) + flow.xy * shift * (vec2(uDenseSize) / uLevel0Px);
  ivec2 b = ivec2(floor(dst));
  vec2 f = fract(dst);

  vec4 w = vec4(
    (1.0 - f.x) * (1.0 - f.y),
    f.x * (1.0 - f.y),
    (1.0 - f.x) * f.y,
    f.x * f.y
  );
  float peak = max(max(w.x, w.y), max(w.z, w.w));
  w /= max(peak, 1e-6);

  uint id = uint(p.y * uDenseSize.x + p.x);
  splatOwner(b + ivec2(0, 0), w.x, quality, reliable, id);
  splatOwner(b + ivec2(1, 0), w.y, quality, reliable, id);
  splatOwner(b + ivec2(0, 1), w.z, quality, reliable, id);
  splatOwner(b + ivec2(1, 1), w.w, quality, reliable, id);
}
"""

    /**
     * Pass 5 (per synthesized frame, 320x180):
     * Strict 4-state visibility resolve preserving actual projected owner scores and GPU phase.
     * Rejects out-of-bounds endpoints and high cross-frame luminance errors instead of forcing bad matches.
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

bool insideUV(vec2 uv) {
  return all(greaterThanEqual(uv, vec2(0.0))) && all(lessThanEqual(uv, vec2(1.0)));
}

float ownerScore(uint key) {
  return float((key >> 16u) & 0x7FFFu) / 32767.0;
}

ivec2 ownerCoord(uint key) {
  int id = int(key & 0xFFFFu);
  return ivec2(id % uDenseSize.x, id / uDenseSize.x);
}

void main() {
  ivec2 c = ivec2(gl_GlobalInvocationID.xy);
  if (c.x >= uDenseSize.x || c.y >= uDenseSize.y || show != 0) return;

  float t = clamp(float(phase) / 256.0, 0.0, 1.0);
  int stride = uDenseSize.x * uDenseSize.y;
  int idx = c.y * uDenseSize.x + c.x;

  uint keyP = owners[idx];
  uint keyC = owners[stride + idx];
  float sP = ownerScore(keyP);
  float sC = ownerScore(keyC);

  vec2 dP = vec2(0.0);
  vec2 dC = vec2(0.0);
  vec4 trP = vec4(0.0);
  vec4 trC = vec4(0.0);

  if (keyP != 0u) {
    ivec2 a = ownerCoord(keyP);
    dP = texelFetch(uDenseF, a, 0).xy;
    trP = texelFetch(uFbF, a, 0);
  }
  if (keyC != 0u) {
    ivec2 a = ownerCoord(keyC);
    dC = -texelFetch(uDenseB, a, 0).xy;
    trC = texelFetch(uFbB, a, 0);
  }

  bool hasP = keyP != 0u && sP >= 0.10;
  bool hasC = keyC != 0u && sC >= 0.10;
  bool goodP = hasP && (keyP & 0x80000000u) != 0u && trP.r >= 0.55;
  bool goodC = hasC && (keyC & 0x80000000u) != 0u && trC.r >= 0.55;
  bool onlyP = hasP && trP.g > 0.55;
  bool onlyC = hasC && trC.g > 0.55;

  vec2 delta = dP - dC;
  bool compatible = dot(delta, delta) <= 1.25 * 1.25;

  int vis = INVALID;
  if (goodP && goodC && compatible) {
    vis = BOTH;
  } else if (goodP && !goodC) {
    vis = PREV_ONLY;
  } else if (goodC && !goodP) {
    vis = CUR_ONLY;
  } else if (goodP && goodC) {
    if (sP > 1.40 * sC) vis = PREV_ONLY;
    else if (sC > 1.40 * sP) vis = CUR_ONLY;
  } else if (onlyP && !onlyC) {
    vis = PREV_ONLY;
  } else if (onlyC && !onlyP) {
    vis = CUR_ONLY;
  }

  vec2 uv = (vec2(c) + 0.5) / vec2(uDenseSize);
  vec2 d = vec2(0.0);
  float gp = -1.0;
  float gc = -1.0;
  float conf = 0.0;

  if (vis == BOTH) {
    d = (sP * dP + sC * dC) / max(sP + sC, 1e-6);
    conf = 0.5 * (sP + sC);
  } else if (vis == PREV_ONLY) {
    d = dP;
    conf = sP;
  } else if (vis == CUR_ONLY) {
    d = dC;
    conf = sC;
  }

  vec2 dv = d / uLevel0Px;
  vec2 p = uv - t * dv;
  vec2 q = uv + (1.0 - t) * dv;

  bool useP = (vis == BOTH || vis == PREV_ONLY) && insideUV(p);
  bool useC = (vis == BOTH || vis == CUR_ONLY) && insideUV(q);
  if (useP) gp = textureLod(uPrevL0, p, 0.0).r;
  if (useC) gc = textureLod(uCurL0, q, 0.0).r;

  if (useP && useC) {
    float errorY = abs(gp - gc);
    float photo = 1.0 - smoothstep(0.055, 0.16, errorY);
    conf *= photo;
    if (photo < 0.10) {
      useP = false;
      useC = false;
    }
  }

  if (!useP) gp = -1.0;
  if (!useC) gc = -1.0;

  if (!useP && !useC) {
    vis = INVALID;
    d = vec2(0.0);
    conf = 0.0;
  } else if (useP && useC) {
    vis = BOTH;
  } else {
    vis = useP ? PREV_ONLY : CUR_ONLY;
  }

  imageStore(uTrajectory, c, vec4(d, gp, gc));
  imageStore(uConfidence, c, vec4(clamp(conf, 0.0, 1.0), float(vis) / 3.0, sP, sC));
}
"""

    /**
     * Pass 6 (full output resolution):
     * Adaptive edge-aware 4-candidate reconstruction with:
     * - Unified BT.601 luma matching LUMA pyramid
     * - Photometric verification on the 2-tap coherent fast path
     * - Motion-layer gating (`layerGate`) preventing cross-layer double-outline blending
     * - Smooth temporal fallback on INVALID instead of hard 0.5 jump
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
  return dot(c, vec3(0.299, 0.587, 0.114));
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

  float edge = (vp * abs(yp - h.z) + vc * abs(yc - h.w)) / max(vp + vc, 1.0);
  float photo = vp * vc * abs(yp - yc);
  edge = max(edge - 0.018, 0.0);
  photo = max(photo - 0.025, 0.0);

  float rangeW = exp2(-min(edge, 0.25) * 18.0 - min(photo, 0.25) * 12.0);
  res.color = (validP && validC) ? mix(P, C, t) : (validP ? P : C);
  res.weight = spatial * conf * rangeW;
  return res;
}

float layerGate(vec4 h, vec4 winner) {
  vec2 dv = h.xy - winner.xy;
  float motion = 1.0 - smoothstep(0.60 * 0.60, 1.60 * 1.60, dot(dv, dv));
  bool commonP = h.z >= 0.0 && winner.z >= 0.0;
  bool commonC = h.w >= 0.0 && winner.w >= 0.0;
  return (commonP || commonC) ? motion : 0.0;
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

  // Photometrically verified 2-tap coherent fast path
  float spread = max(
    max(sqrLen(h00.xy - h10.xy), sqrLen(h00.xy - h01.xy)),
    sqrLen(h00.xy - h11.xy)
  );
  bool allBothValid = h00.z >= 0.0 && h00.w >= 0.0 &&
                      h10.z >= 0.0 && h10.w >= 0.0 &&
                      h01.z >= 0.0 && h01.w >= 0.0 &&
                      h11.z >= 0.0 && h11.w >= 0.0;
  float minConf = min(min(k00, k10), min(k01, k11));

  if (spread < 0.25 && allBothValid && minConf > 0.72) {
    vec2 dFast = mix(mix(h00.xy, h10.xy, f.x), mix(h01.xy, h11.xy, f.x), f.y);
    vec2 dv = dFast / uLevel0Px;
    vec2 p = vTexCoord - t * dv;
    vec2 q = vTexCoord + (1.0 - t) * dv;
    if (insideUV(p) && insideUV(q)) {
      vec3 P = textureLod(uPrev, p, 0.0).rgb;
      vec3 C = textureLod(uCur, q, 0.0).rgb;
      if (abs(luma(P) - luma(C)) < 0.085) {
        outColor = vec4(mix(P, C, t), 1.0);
        return;
      }
    }
  }

  Candidate a = evaluateCandidate(vTexCoord, h00, k00, (1.0 - f.x) * (1.0 - f.y), t);
  Candidate c = evaluateCandidate(vTexCoord, h10, k10, f.x * (1.0 - f.y), t);
  Candidate d = evaluateCandidate(vTexCoord, h01, k01, (1.0 - f.x) * f.y, t);
  Candidate e = evaluateCandidate(vTexCoord, h11, k11, f.x * f.y, t);

  vec4 w = vec4(a.weight, c.weight, d.weight, e.weight);
  float best = w.x;
  vec4 winner = h00;
  if (w.y > best) { best = w.y; winner = h10; }
  if (w.z > best) { best = w.z; winner = h01; }
  if (w.w > best) { best = w.w; winner = h11; }

  if (best < 0.003) {
    vec3 A = textureLod(uPrev, vTexCoord, 0.0).rgb;
    vec3 B = textureLod(uCur, vTexCoord, 0.0).rgb;
    outColor = vec4(mix(A, B, t), 1.0);
    return;
  }

  // Suppress incompatible motion layers before smoothing within the winning layer
  w *= vec4(
    layerGate(h00, winner),
    layerGate(h10, winner),
    layerGate(h01, winner),
    layerGate(h11, winner)
  );
  w *= smoothstep(vec4(0.20 * best), vec4(0.85 * best), w);

  float sumW = dot(w, vec4(1.0));
  vec3 rgb = (a.color * w.x + c.color * w.y + d.color * w.z + e.color * w.w) / max(sumW, 1e-6);
  outColor = vec4(clamp(rgb, 0.0, 1.0), 1.0);
}
"""
}
