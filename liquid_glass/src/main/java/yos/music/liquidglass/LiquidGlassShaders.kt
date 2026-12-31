package yos.music.liquidglass

/**
 * Android AGSL (API 33+) port of prism_ui/shaders/liquid_glass.frag (GPL-3.0).
 *
 * Expects uBackdrop to be supplied via RenderEffect.createRuntimeShaderEffect
 * (optionally chained after RenderEffect.createBlurEffect or dual-layer haze
 * RenderEffect.createBlendModeEffect). Coordinates inside uBackdrop are in
 * pixels with an optional uniform bleed margin (uBleedPx) around the pane so
 * outward lens refraction, dispersion, and blur read authentic pixels past the rim.
 */
const val LIQUID_GLASS_CORE_SHADER = """
uniform shader uBackdrop;
uniform float2 uBackdropSizePx;
uniform float uBleedPx;
uniform float uDensity;
uniform float uPreBlurPx;
uniform float4 uShape;         // widthDp, heightDp, bevelDp, frostSigmaDp
uniform float4 uCorners;       // tl, tr, br, bl in dp
uniform float4 uCurves[12];    // superellipse octant curves (4 corners x 3)
uniform float3 uOptics;        // refractionDp (<0 = lens), saturation, brightness
uniform float4 uTint;          // straight RGBA
uniform float3 uLight;         // rim, rimWidthDp, endShade
uniform float4 uGlow;          // centerXdp, centerYdp, glowStrength, contrast
uniform float2 uGlowSpread;    // reachDp, wash
uniform float3 uEdge;          // hairline, dispersionDp, rimBlurDp
uniform float3 uGround;        // straight RGB
uniform float4 uRim;           // rimTail, rimFocus, rimAdded, hairlineSide
uniform float4 uInner;         // leftDp, topDp, rightDp, bottomDp
uniform float4 uShineTurns[2];
uniform float4 uShineLit[2];
uniform float4 uShineEnds[3];
uniform float4 uShineShares[3];

const float3 kLuma = float3(0.2126, 0.7152, 0.0722);
const float kGoldenAngle = 2.39996322973;
const float kFrostReach = 2.07846096908;
const float kLine = 0.67;
const float kLineCap = 0.298;
const float kCornerGap = 0.03;
const float kEndShade = 3.0;
const float kPartReach = 10.0;
const float kPartHold = 7.0;
const float kRimTail = 4.5;

float4 texel(float2 pixel) {
    float2 clamped = clamp(pixel, float2(0.5), max(uBackdropSizePx - float2(0.5), float2(0.5)));
    return float4(uBackdrop.eval(clamped));
}

float4 sampleGlass(float2 pointDp) {
    return texel(pointDp * uDensity + float2(uBleedPx));
}

float4 frostDisc16(float2 center, float reach, float falloff) {
    float decay = exp(-falloff / 16.0);
    float weight = sqrt(decay);
    float2 turn = float2(cos(kGoldenAngle), sin(kGoldenAngle));
    float2 ray = float2(1.0, 0.0);
    float4 sum = float4(0.0);
    float total = 0.0;
    for (int i = 0; i < 16; i++) {
        float spread = sqrt((float(i) + 0.5) / 16.0);
        sum += texel(center + ray * reach * spread) * weight;
        total += weight;
        weight *= decay;
        ray = float2(ray.x * turn.x - ray.y * turn.y, ray.x * turn.y + ray.y * turn.x);
    }
    return sum / max(total, 1e-4);
}

float4 frostDisc32(float2 center, float reach, float falloff) {
    float decay = exp(-falloff / 32.0);
    float weight = sqrt(decay);
    float2 turn = float2(cos(kGoldenAngle), sin(kGoldenAngle));
    float2 ray = float2(1.0, 0.0);
    float4 sum = float4(0.0);
    float total = 0.0;
    for (int i = 0; i < 32; i++) {
        float spread = sqrt((float(i) + 0.5) / 32.0);
        sum += texel(center + ray * reach * spread) * weight;
        total += weight;
        weight *= decay;
        ray = float2(ray.x * turn.x - ray.y * turn.y, ray.x * turn.y + ray.y * turn.x);
    }
    return sum / max(total, 1e-4);
}

float4 sampleFrosted(float2 pointDp, float frostDp) {
    float sigma = frostDp * uDensity;
    float extraSq = max(sigma * sigma - uPreBlurPx * uPreBlurPx, 0.0);
    float extra = sqrt(extraSq);
    float reach = max(extra - 0.5, 0.0) * kFrostReach;
    if (reach <= 0.15) {
        return sampleGlass(pointDp);
    }
    float ratio = reach / max(extra, 1e-3);
    float falloff = 0.5 * ratio * ratio;
    float2 center = pointDp * uDensity + float2(uBleedPx);
    if (extra <= 2.5) {
        return frostDisc16(center, reach, falloff);
    }
    return frostDisc32(center, reach, falloff);
}

float roundedBoxDistance(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

float2 roundedBoxNormal(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    float2 n = (q.x > 0.0 && q.y > 0.0)
        ? normalize(q)
        : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    return n * float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
}

float octantInset(float2 point, float a, float4 curve, float2 center) {
    float2 fromCenter = point - center;
    float2 toJoint = curve.yz - center;
    if (toJoint.x * fromCenter.y < toJoint.y * fromCenter.x) {
        return curve.w - length(fromCenter);
    }
    float n = curve.x;
    float2 s = max(point, float2(0.0)) / max(a, 1e-4);
    float major = max(max(s.x, s.y), 1e-4);
    float ratio = max(min(s.x, s.y) / major, 1e-5);
    float norm = major * pow(1.0 + pow(ratio, n), 1.0 / n);
    float2 sn = max(s / max(norm, 1e-4), float2(1e-5));
    float2 slope = pow(sn, float2(n - 1.0));
    return a * (1.0 - norm) / max(length(slope), 1e-4);
}

float cornerInset(float2 p, float2 halfSize) {
    float2 side = step(float2(0.0), p);
    float4 along = mix(
        mix(uCurves[0], uCurves[3], side.x),
        mix(uCurves[9], uCurves[6], side.x),
        side.y
    );
    float4 across = mix(
        mix(uCurves[1], uCurves[4], side.x),
        mix(uCurves[10], uCurves[7], side.x),
        side.y
    );
    float4 centers = mix(
        mix(uCurves[2], uCurves[5], side.x),
        mix(uCurves[11], uCurves[8], side.x),
        side.y
    );
    float2 q = abs(p);
    if (along.x < 2.0) {
        return min(halfSize.x - q.x, halfSize.y - q.y);
    }
    float c = halfSize.x - halfSize.y;
    if (q.y + c >= q.x) {
        return octantInset(float2(q.x, q.y + c), halfSize.x, along, centers.xy);
    }
    return octantInset(float2(q.y, q.x - c), halfSize.y, across, centers.zw);
}

float shineAcross(float a, float b) {
    float sum = 0.0;
    float start = 0.0;
    for (int i = 0; i < 3; i++) {
        float4 ends = uShineEnds[i];
        float4 starts = float4(start, ends.xyz);
        sum += dot(
            uShineShares[i],
            max(min(float4(b), ends) - max(float4(a), starts), 0.0)
        );
        start = ends.w;
    }
    return sum / max(b - a, 1e-4);
}

float shineAround(float turn) {
    float4 startTurns = uShineTurns[0];
    float4 lastTurns = uShineTurns[1];
    float4 startLit = uShineLit[0];
    float4 lastLit = uShineLit[1];
    float4 firstEnds = float4(startTurns.yzw, lastTurns.x);
    float3 lastEnds = lastTurns.yzw;
    float4 firstRise = float4(startLit.yzw, lastLit.x) - startLit;
    float3 lastRise = lastLit.yzw - lastLit.xyz;
    return startLit.x
        + dot(firstRise, clamp((turn - startTurns) / max(firstEnds - startTurns, float4(1e-5)), 0.0, 1.0))
        + dot(lastRise, clamp((turn - lastTurns.xyz) / max(lastEnds - lastTurns.xyz, float3(1e-5)), 0.0, 1.0));
}

half4 main(float2 fragCoord) {
    float invDensity = 1.0 / max(uDensity, 1e-3);
    float2 point = (fragCoord - float2(uBleedPx)) * invDensity;
    float2 paneSize = uShape.xy;
    if (point.x < -1.0 || point.y < -1.0 || point.x > paneSize.x + 1.0 || point.y > paneSize.y + 1.0) {
        return half4(0.0);
    }

    float2 halfSize = paneSize * 0.5;
    float halfMinor = min(halfSize.x, halfSize.y);
    float2 centered = point - halfSize;

    bool hasInner = uInner.z > uInner.x && uInner.w > uInner.y;
    bool inner = hasInner
        && point.x > uInner.x + invDensity
        && point.y > uInner.y + invDensity
        && point.x < uInner.z - invDensity
        && point.y < uInner.w - invDensity;

    float inset = 0.0;
    float2 normal = float2(0.0, -1.0);
    float edge = 0.0;
    bool lens = uOptics.x < 0.0;
    float2 shift = float2(0.0);
    float frost = uShape.w;

    if (!inner) {
        bool lit = uEdge.x > 0.0 || uRim.w > 0.0 || uLight.x > 0.0;
        float traced = max(
            lit ? kLine + uLight.y : 0.0,
            uShineLit[0].x > 0.0 ? uShineEnds[2].w : 0.0
        );
        float2 side = step(float2(0.0), centered);
        float radius = min(
            mix(
                mix(uCorners.x, uCorners.y, side.x),
                mix(uCorners.w, uCorners.z, side.x),
                side.y
            ),
            halfMinor
        );
        inset = max(-roundedBoxDistance(centered, halfSize, radius), 0.0);
        normal = roundedBoxNormal(centered, halfSize, radius);
        edge = inset;
        if (traced > 0.0 && inset < traced + invDensity + kCornerGap * radius) {
            edge = max(cornerInset(centered, halfSize), 0.0);
        }

        float bevel = max(min(uShape.z, halfMinor * 0.5), 1e-3);
        float rise = 1.0 - clamp(inset / bevel, 0.0, 1.0);
        if (lens) {
            shift = normal * -uOptics.x
                * smoothstep(0.0, bevel, inset)
                * (1.0 - smoothstep(bevel, halfMinor, inset));
        } else {
            float depth = min(uOptics.x, halfMinor) * (1.0 - sqrt(max(1.0 - rise * rise, 0.0)));
            shift = -normal * depth;
        }
        frost = uShape.w + uEdge.z * rise * rise;
    }

    float4 base = sampleFrosted(point + shift, frost);
    if (!inner && uEdge.y > 0.0 && inset < kPartReach) {
        float2 part = normal.yx * 0.5 * uEdge.y
            * (0.6 + 0.4 * abs(normal.y) * max(1.0 - inset / kPartHold, 0.0))
            * (1.0 - smoothstep(kPartHold, kPartReach, inset));
        float4 red = sampleFrosted(point + shift + part, frost);
        float4 blue = sampleFrosted(point + shift - part, frost);
        float3 covers = float3(red.a, base.a, blue.a);
        float widest = max(base.a, max(red.a, blue.a));
        base = float4(
            float3(red.r, base.g, blue.b) + (widest - covers) * uGround,
            widest
        );
    }

    float alpha = base.a;
    float3 color = base.rgb / max(alpha, 1e-4);
    color = mix(float3(dot(color, kLuma)), color, uOptics.y) * uOptics.z;
    if (!inner && uLight.z > 0.0) {
        color *= 1.0 - uLight.z * abs(normal.x) * exp(-inset / kEndShade);
    }

    float clash = 0.0;
    if (uGlow.w != 0.0) {
        float4 behind = (
            sampleGlass(halfSize)
            + sampleGlass(halfSize * float2(0.4, 0.6))
            + sampleGlass(halfSize * float2(1.6, 0.6))
            + sampleGlass(halfSize * float2(0.4, 1.4))
            + sampleGlass(halfSize * float2(1.6, 1.4))
        ) * 0.2;
        float behindLuma = dot(behind.rgb / max(behind.a, 1e-4), kLuma);
        clash = clamp(
            (sign(uGlow.w) * (dot(uTint.rgb, kLuma) - behindLuma) - 0.3) / 0.5,
            0.0,
            1.0
        );
    }
    float cover = uTint.a + (1.0 - uTint.a) * clash * abs(uGlow.w);
    float coverage = alpha * (1.0 - cover) + cover;
    float3 glass = color * alpha * (1.0 - cover) + uTint.rgb * cover;

    if (!inner) {
        float within = max(edge - kLine, 0.0);
        float facing;
        if (lens) {
            facing = smoothstep(0.65, 0.95, abs(normal.y));
        } else {
            float rise2 = normal.y * normal.y;
            float rise4 = rise2 * rise2;
            float rise16 = rise4 * rise4 * rise4 * rise4;
            facing = mix(rise2, 0.5 * rise2 * abs(normal.y) * (1.0 + rise16), uRim.y);
        }
        float band = clamp(1.0 - within / max(uLight.y, 1e-3), 0.0, 1.0);
        float tail = clamp(1.0 - max(inset - kLine, 0.0) / kRimTail, 0.0, 1.0);
        float shine = min(uLight.x * facing * mix(band, tail, uRim.x), 1.0);
        glass += (float3(coverage) - (1.0 - uRim.z) * glass) * shine;

        float line = clamp((kLine - edge) * uDensity + 0.5, 0.0, 1.0);
        float across = abs(normal.x);
        float darken = mix(uEdge.x, uRim.w, across * across * across);
        if ((uEdge.x > 0.0 || uRim.w > 0.0) && line > 0.0) {
            float4 under = sampleGlass(point);
            float3 dark = max(under.rgb - kLineCap * under.a, 0.22 * under.rgb);
            glass = mix(glass, mix(under.rgb, dark, darken), line);
            coverage = mix(coverage, under.a, line);
        }
    }

    if (uGlow.z > 0.0) {
        float2 toGlow = point - uGlow.xy;
        float reach = max(uGlowSpread.x * uGlowSpread.x, 1.0);
        glass += uGlow.z * coverage
            * mix(exp(-dot(toGlow, toGlow) / reach), 1.0, uGlowSpread.y);
    }

    if (!inner && uShineLit[0].x > 0.0 && edge < uShineEnds[2].w + invDensity) {
        float turn = atan(abs(centered.x), max(abs(centered.y), 1e-5));
        float pixel = 0.5 * invDensity;
        glass += coverage * shineAround(turn)
            * shineAcross(max(edge - pixel, 0.0), edge + pixel);
    }

    return half4(half3(min(glass, float3(coverage))), half(coverage));
}
"""

/**
 * Multi-pill smooth-min (Goo) variant of LIQUID_GLASS_CORE_SHADER for
 * neighboring pill buttons that merge smoothly when pressed together.
 */
const val LIQUID_GLASS_GOO_SHADER = """
uniform shader uBackdrop;
uniform float2 uBackdropSizePx;
uniform float uBleedPx;
uniform float uDensity;
uniform float4 uShape;         // widthDp, heightDp, bevelDp, frostSigmaDp
uniform float3 uOptics;        // refractionDp, saturation, brightness
uniform float4 uTint;          // straight RGBA
uniform float3 uLight;         // rim, rimWidthDp, endShade
uniform float4 uGlow;          // centerXdp, centerYdp, glowStrength, contrast
uniform float2 uGlowSpread;    // reachDp, wash
uniform float3 uEdge;          // hairline, dispersionDp, rimBlurDp
uniform float4 uRim;           // rimTail, rimFocus, rimAdded, hairlineSide
uniform float4 uPills[6];      // centerX, centerY, halfW, halfH in dp
uniform float4 uGoo[2];        // [count, k1, k2, k3], [k4, k5, firstRadius, 0]

const float3 kLuma = float3(0.2126, 0.7152, 0.0722);
const float kLine = 0.67;
const float kLineCap = 0.298;
const float kRimTail = 4.5;

float4 texel(float2 pixel) {
    float2 clamped = clamp(pixel, float2(0.5), max(uBackdropSizePx - float2(0.5), float2(0.5)));
    return float4(uBackdrop.eval(clamped));
}

float4 sampleGlass(float2 pointDp) {
    return texel(pointDp * uDensity + float2(uBleedPx));
}

float roundedBoxDistance(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

float2 roundedBoxNormal(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + radius;
    float2 n = (q.x > 0.0 && q.y > 0.0)
        ? normalize(q)
        : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    return n * float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
}

half4 main(float2 fragCoord) {
    float invDensity = 1.0 / max(uDensity, 1e-3);
    float2 point = (fragCoord - float2(uBleedPx)) * invDensity;

    float d = 1e4;
    float2 n = float2(0.0, -1.0);
    for (int i = 0; i < 6; i++) {
        if (float(i) < uGoo[0].x) {
            float4 pill = uPills[i];
            float2 q = point - pill.xy;
            bool rounded = (i == 0 && uGoo[1].z > 0.0);
            float radius = rounded
                ? min(uGoo[1].z, min(pill.z, pill.w))
                : min(pill.z, pill.w);
            float di = roundedBoxDistance(q, pill.zw, radius);
            float2 ni = roundedBoxNormal(q, pill.zw, radius);
            float k = max(
                i == 1 ? uGoo[0].y
                    : i == 2 ? uGoo[0].z
                    : i == 3 ? uGoo[0].w
                    : i == 4 ? uGoo[1].x
                    : uGoo[1].y,
                1e-3
            );
            float h = i == 0 ? 0.0 : clamp(0.5 + 0.5 * (di - d) / k, 0.0, 1.0);
            d = mix(di, d, h) - k * h * (1.0 - h);
            float2 m = mix(ni, n, h);
            n = dot(m, m) > 1e-8 ? normalize(m) : n;
        }
    }

    float aa = clamp(-d * uDensity + 0.5, 0.0, 1.0);
    if (aa <= 0.0) {
        return half4(0.0);
    }

    float inset = max(-d, 0.0);
    float halfMinor = min(uShape.x, uShape.y) * 0.5;
    float bevel = max(min(uShape.z, halfMinor * 0.5), 1e-3);
    float rise = 1.0 - clamp(inset / bevel, 0.0, 1.0);
    float depth = min(uOptics.x, halfMinor) * (1.0 - sqrt(max(1.0 - rise * rise, 0.0)));
    float2 shift = -n * depth;

    float4 base = sampleGlass(point + shift);
    float alpha = base.a;
    float3 color = base.rgb / max(alpha, 1e-4);
    color = mix(float3(dot(color, kLuma)), color, uOptics.y) * uOptics.z;

    float cover = uTint.a;
    float coverage = alpha * (1.0 - cover) + cover;
    float3 glass = color * alpha * (1.0 - cover) + uTint.rgb * cover;

    float within = max(inset - kLine, 0.0);
    float rise2 = n.y * n.y;
    float rise4 = rise2 * rise2;
    float rise16 = rise4 * rise4 * rise4 * rise4;
    float facing = mix(rise2, 0.5 * rise2 * abs(n.y) * (1.0 + rise16), uRim.y);
    float band = clamp(1.0 - within / max(uLight.y, 1e-3), 0.0, 1.0);
    float tail = clamp(1.0 - max(inset - kLine, 0.0) / kRimTail, 0.0, 1.0);
    float shine = min(uLight.x * facing * mix(band, tail, uRim.x), 1.0);
    glass += (float3(coverage) - (1.0 - uRim.z) * glass) * shine;

    float line = clamp((kLine - inset) * uDensity + 0.5, 0.0, 1.0);
    float across = abs(n.x);
    float darken = mix(uEdge.x, uRim.w, across * across * across);
    if ((uEdge.x > 0.0 || uRim.w > 0.0) && line > 0.0) {
        float4 under = sampleGlass(point);
        float3 dark = max(under.rgb - kLineCap * under.a, 0.22 * under.rgb);
        glass = mix(glass, mix(under.rgb, dark, darken), line);
        coverage = mix(coverage, under.a, line);
    }

    if (uGlow.z > 0.0) {
        float2 toGlow = point - uGlow.xy;
        float reach = max(uGlowSpread.x * uGlowSpread.x, 1.0);
        glass += uGlow.z * coverage
            * mix(exp(-dot(toGlow, toGlow) / reach), 1.0, uGlowSpread.y);
    }

    return half4(half3(min(glass, float3(coverage)) * aa), half(coverage * aa));
}
"""

/**
 * Single-tap feather & atmospheric veil shader paired with a 1/4-resolution
 * hardware [android.graphics.RenderEffect.createBlurEffect] for floating top
 * bars. Replaces the previous 4-pass full-res 33-tap AGSL chain (132 fetches +
 * 64 exp() per pixel) with 1 texel fetch at 1/16th pixel count while keeping a
 * seamless, zero-seam progressive fade and strict bounds clipping.
 *
 * - uParams.x = progress (0..1)
 * - uParams.y = direction (0.0 = max blur at y=0, 1.0 = max blur at y=height)
 * - uParams.z = curveExponent
 */
const val LIQUID_GLASS_PROGRESSIVE_VEIL_SHADER = """
uniform shader uBlurred;
uniform float2 uSizePx;
uniform float3 uParams;
uniform float4 uVeil; // straight RGB + maxAlpha

half4 main(float2 fragCoord) {
    if (fragCoord.x < 0.0 || fragCoord.y < 0.0 || fragCoord.x > uSizePx.x || fragCoord.y > uSizePx.y) {
        return half4(0.0);
    }
    float h = max(uSizePx.y, 1.0);
    float rawT = uParams.y < 0.5
        ? clamp(1.0 - fragCoord.y / h, 0.0, 1.0)
        : clamp(fragCoord.y / h, 0.0, 1.0);
    float curved = pow(rawT, max(uParams.z, 0.25));
    float progress = clamp(uParams.x, 0.0, 1.0);
    float blurMask = smoothstep(0.0, 1.0, curved) * progress;
    if (blurMask <= 0.002) {
        return half4(0.0);
    }

    float2 clamped = clamp(fragCoord, float2(0.5), max(uSizePx - float2(0.5), float2(0.5)));
    float4 blurred = float4(uBlurred.eval(clamped));
    float baseAlpha = clamp(blurred.a, 0.0, 1.0);
    float3 rgb = blurred.rgb + uVeil.rgb * (1.0 - baseAlpha);

    float veilEase = smoothstep(0.0, 1.0, rawT);
    float veilCover = clamp(uVeil.a * veilEase * veilEase * progress, 0.0, 1.0);
    float3 outRgb = mix(rgb, uVeil.rgb, veilCover);

    float outAlpha = clamp(max(blurMask, veilCover), 0.0, 1.0);
    return half4(half3(outRgb * outAlpha), half(outAlpha));
}
"""

/**
 * Half-resolution Stage 1 (Nyquist band-limiting prefilter, 1D Horizontal & Vertical)
 * for true variable-radius progressive content blur in [LiquidGlassQuality.ULTRA].
 *
 * Early-outs to 1 tap where blur sigma is small (trailing half of the bar), and
 * limits tap count to 15 taps/pass at 0.5x resolution (~1/4 pixels) so total GPU
 * cost drops ~7x compared to full-resolution 33-tap passes while preventing any
 * grid / dot-matrix aliasing on crisp text.
 */
const val LIQUID_GLASS_PROGRESSIVE_PREFILTER_H_SHADER = """
uniform shader uContent;
uniform float2 uSizePx;
uniform float3 uParams;

float4 sampleClamped(float2 p) {
    float2 c = clamp(p, float2(0.5), max(uSizePx - float2(0.5), float2(0.5)));
    return float4(uContent.eval(c));
}

half4 main(float2 fragCoord) {
    float h = max(uSizePx.y, 1.0);
    float rawT = uParams.y < 0.5
        ? clamp(1.0 - fragCoord.y / h, 0.0, 1.0)
        : clamp(fragCoord.y / h, 0.0, 1.0);
    float curved = pow(rawT, max(uParams.z, 0.25));
    float blurT = smoothstep(0.0, 1.0, curved);
    float sigma = uParams.x * blurT;

    float coarseRadius = min(sigma * 2.20, uSizePx.x * 0.45);
    float coarseStep = coarseRadius / 8.0;
    float fineSigma = coarseStep * 0.90;
    if (fineSigma <= 0.48) {
        return half4(sampleClamped(fragCoord));
    }

    float fineRadius = min(fineSigma * 2.05, 10.0);
    float stepPx = fineRadius / 4.0;
    float invTwoSigmaSq = 0.5 / max(fineSigma * fineSigma, 1e-3);
    // Gaussian weight w(i) = r^(i*i). Consecutive ratios are r, r^3, r^5, ...
    float ratio = exp(-(stepPx * stepPx) * invTwoSigmaSq);
    float ratioStep = ratio * ratio;
    float w = 1.0;

    float4 sum = sampleClamped(fragCoord);
    float total = 1.0;
    for (int i = 1; i <= 4; i++) {
        float offset = float(i) * stepPx;
        w *= ratio;
        ratio *= ratioStep;
        sum += (sampleClamped(float2(fragCoord.x + offset, fragCoord.y))
              + sampleClamped(float2(fragCoord.x - offset, fragCoord.y))) * w;
        total += 2.0 * w;
    }
    return half4(sum / max(total, 1e-4));
}
"""

const val LIQUID_GLASS_PROGRESSIVE_PREFILTER_V_SHADER = """
uniform shader uPreH;
uniform float2 uSizePx;
uniform float3 uParams;

float4 sampleClamped(float2 p) {
    float2 c = clamp(p, float2(0.5), max(uSizePx - float2(0.5), float2(0.5)));
    return float4(uPreH.eval(c));
}

half4 main(float2 fragCoord) {
    float h = max(uSizePx.y, 1.0);
    float rawT = uParams.y < 0.5
        ? clamp(1.0 - fragCoord.y / h, 0.0, 1.0)
        : clamp(fragCoord.y / h, 0.0, 1.0);
    float curved = pow(rawT, max(uParams.z, 0.25));
    float blurT = smoothstep(0.0, 1.0, curved);
    float sigma = uParams.x * blurT;

    float coarseRadius = min(sigma * 2.20, h * 0.65);
    float coarseStep = coarseRadius / 8.0;
    float fineSigma = coarseStep * 0.90;
    if (fineSigma <= 0.48) {
        return half4(sampleClamped(fragCoord));
    }

    float fineRadius = min(fineSigma * 2.05, 10.0);
    float stepPx = fineRadius / 4.0;
    float invTwoSigmaSq = 0.5 / max(fineSigma * fineSigma, 1e-3);
    // Gaussian weight w(i) = r^(i*i). Consecutive ratios are r, r^3, r^5, ...
    float ratio = exp(-(stepPx * stepPx) * invTwoSigmaSq);
    float ratioStep = ratio * ratio;
    float w = 1.0;

    float4 sum = sampleClamped(fragCoord);
    float total = 1.0;
    for (int i = 1; i <= 4; i++) {
        float offset = float(i) * stepPx;
        w *= ratio;
        ratio *= ratioStep;
        sum += (sampleClamped(float2(fragCoord.x, fragCoord.y + offset))
              + sampleClamped(float2(fragCoord.x, fragCoord.y - offset))) * w;
        total += 2.0 * w;
    }
    return half4(sum / max(total, 1e-4));
}
"""

/**
 * Half-resolution Stage 2 Pass 1 (1D Horizontal, 17 taps) of true variable-radius
 * progressive Gaussian content blur for [LiquidGlassQuality.ULTRA].
 */
const val LIQUID_GLASS_PROGRESSIVE_BLUR_H_SHADER = """
uniform shader uContent;
uniform float2 uSizePx;
uniform float3 uParams;

float4 sampleClamped(float2 p) {
    float2 c = clamp(p, float2(0.5), max(uSizePx - float2(0.5), float2(0.5)));
    return float4(uContent.eval(c));
}

half4 main(float2 fragCoord) {
    float h = max(uSizePx.y, 1.0);
    float rawT = uParams.y < 0.5
        ? clamp(1.0 - fragCoord.y / h, 0.0, 1.0)
        : clamp(fragCoord.y / h, 0.0, 1.0);
    float curved = pow(rawT, max(uParams.z, 0.25));
    float blurT = smoothstep(0.0, 1.0, curved);
    float sigma = uParams.x * blurT;
    if (sigma <= 0.35) {
        return half4(sampleClamped(fragCoord));
    }

    float radius = min(sigma * 2.00, uSizePx.x * 0.45);
    float stepPx = radius / 6.0;
    float invTwoSigmaSq = 0.5 / max(sigma * sigma, 1e-3);
    // Gaussian weight w(i) = r^(i*i). Consecutive ratios are r, r^3, r^5, ...
    float ratio = exp(-(stepPx * stepPx) * invTwoSigmaSq);
    float ratioStep = ratio * ratio;
    float w = 1.0;

    float4 sum = sampleClamped(fragCoord);
    float total = 1.0;
    for (int i = 1; i <= 6; i++) {
        float offset = float(i) * stepPx;
        w *= ratio;
        ratio *= ratioStep;
        sum += (sampleClamped(float2(fragCoord.x + offset, fragCoord.y))
              + sampleClamped(float2(fragCoord.x - offset, fragCoord.y))) * w;
        total += 2.0 * w;
    }
    return half4(sum / max(total, 1e-4));
}
"""

/**
 * Half-resolution Stage 2 Pass 2 (1D Vertical, 17 taps + gentle atmospheric veil +
 * seamless trailing-edge feather) of true variable-radius progressive content blur
 * for [LiquidGlassQuality.ULTRA]. Avoids the double-vision ghosting of alpha-masked
 * uniform blur by varying Gaussian sigma continuously to 0 along Y.
 */
const val LIQUID_GLASS_PROGRESSIVE_BLUR_V_SHADER = """
uniform shader uPassH;
uniform float2 uSizePx;
uniform float3 uParams;
uniform float4 uVeil; // straight RGB + maxAlpha

float4 sampleClamped(float2 p) {
    float2 c = clamp(p, float2(0.5), max(uSizePx - float2(0.5), float2(0.5)));
    return float4(uPassH.eval(c));
}

half4 main(float2 fragCoord) {
    if (fragCoord.x < 0.0 || fragCoord.y < 0.0 || fragCoord.x > uSizePx.x || fragCoord.y > uSizePx.y) {
        return half4(0.0);
    }
    float h = max(uSizePx.y, 1.0);
    float rawT = uParams.y < 0.5
        ? clamp(1.0 - fragCoord.y / h, 0.0, 1.0)
        : clamp(fragCoord.y / h, 0.0, 1.0);
    if (rawT <= 0.002) {
        return half4(0.0);
    }

    float curved = pow(rawT, max(uParams.z, 0.25));
    float blurT = smoothstep(0.0, 1.0, curved);
    float sigma = uParams.x * blurT;
    float4 blurred;
    if (sigma <= 0.35) {
        blurred = sampleClamped(fragCoord);
    } else {
        float radius = min(sigma * 2.00, h * 0.65);
        float stepPx = radius / 6.0;
        float invTwoSigmaSq = 0.5 / max(sigma * sigma, 1e-3);
        // Gaussian weight w(i) = r^(i*i). Consecutive ratios are r, r^3, r^5, ...
        float ratio = exp(-(stepPx * stepPx) * invTwoSigmaSq);
        float ratioStep = ratio * ratio;
        float w = 1.0;

        float4 sum = sampleClamped(fragCoord);
        float total = 1.0;
        for (int i = 1; i <= 6; i++) {
            float offset = float(i) * stepPx;
            w *= ratio;
            ratio *= ratioStep;
            sum += (sampleClamped(float2(fragCoord.x, fragCoord.y + offset))
                  + sampleClamped(float2(fragCoord.x, fragCoord.y - offset))) * w;
            total += 2.0 * w;
        }
        blurred = sum / max(total, 1e-4);
    }

    float baseAlpha = clamp(blurred.a, 0.0, 1.0);
    float3 rgb = blurred.rgb + uVeil.rgb * (1.0 - baseAlpha);

    float veilEase = smoothstep(0.0, 1.0, rawT);
    float veilCover = clamp(uVeil.a * veilEase * veilEase * veilEase, 0.0, 1.0);
    float3 outRgb = mix(rgb, uVeil.rgb, veilCover);

    float edgeMask = smoothstep(0.0, 0.28, rawT);
    float outAlpha = clamp(max(baseAlpha, veilCover) * edgeMask, 0.0, 1.0);
    return half4(half3(outRgb * outAlpha), half(outAlpha));
}
"""
