package com.lucasvinicius.musicwallpaper2

import android.opengl.GLES20

internal object WallpaperShaders {

    fun createShaderProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)
        return program
    }

    fun loadShader(type: Int, shaderCode: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, shaderCode)
        GLES20.glCompileShader(shader)
        return shader
    }

    const val VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec2 aTexCoord;
        varying vec2 vTexCoord;
        void main() {
            gl_Position = aPosition;
            vTexCoord = aTexCoord;
        }
    """

    const val PASS1_HORIZONTAL_BLUR_SHADER = """
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vTexCoord;
        uniform samplerExternalOES sOesTexture;
        uniform sampler2D sStaticTexture;
        uniform mat4 uSTMatrix;
        uniform int uMode;
        uniform float uSpread;

        vec2 mirrorCoords(vec2 uv) {
            vec2 m = mod(uv, 2.0);
            if (m.x < 0.0) m.x += 2.0;
            if (m.y < 0.0) m.y += 2.0;
            if (m.x > 1.0) m.x = 2.0 - m.x;
            if (m.y > 1.0) m.y = 2.0 - m.y;
            return clamp(m, vec2(0.005), vec2(0.995));
        }

        vec4 readSource(vec2 uv) {
            vec2 c = mirrorCoords(uv);
            if (uMode == 2) {
                vec2 glUv = vec2(c.x, 1.0 - c.y);
                vec2 tr = (uSTMatrix * vec4(glUv, 0.0, 1.0)).xy;
                return texture2D(sOesTexture, tr);
            } else {
                return texture2D(sStaticTexture, c);
            }
        }

        void main() {
            vec2 d = vec2(uSpread, 0.0);
            vec4 sum = vec4(0.0);
            sum += readSource(vTexCoord - 6.0 * d) * 0.015;
            sum += readSource(vTexCoord - 5.0 * d) * 0.030;
            sum += readSource(vTexCoord - 4.0 * d) * 0.055;
            sum += readSource(vTexCoord - 3.0 * d) * 0.085;
            sum += readSource(vTexCoord - 2.0 * d) * 0.115;
            sum += readSource(vTexCoord - 1.0 * d) * 0.135;
            sum += readSource(vTexCoord)           * 0.130;
            sum += readSource(vTexCoord + 1.0 * d) * 0.135;
            sum += readSource(vTexCoord + 2.0 * d) * 0.115;
            sum += readSource(vTexCoord + 3.0 * d) * 0.085;
            sum += readSource(vTexCoord + 4.0 * d) * 0.055;
            sum += readSource(vTexCoord + 5.0 * d) * 0.030;
            sum += readSource(vTexCoord + 6.0 * d) * 0.015;
            gl_FragColor = sum;
        }
    """

    const val PASS2_VERTICAL_BLUR_SHADER = """
        precision highp float;
        varying vec2 vTexCoord;
        uniform sampler2D sInputTexture;
        uniform vec2 uDir;

        vec2 mirrorCoords(vec2 uv) {
            vec2 m = mod(uv, 2.0);
            if (m.x < 0.0) m.x += 2.0;
            if (m.y < 0.0) m.y += 2.0;
            if (m.x > 1.0) m.x = 2.0 - m.x;
            if (m.y > 1.0) m.y = 2.0 - m.y;
            return clamp(m, vec2(0.005), vec2(0.995));
        }

        void main() {
            vec4 sum = vec4(0.0);
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 6.0 * uDir)) * 0.015;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 5.0 * uDir)) * 0.030;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 4.0 * uDir)) * 0.055;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 3.0 * uDir)) * 0.085;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 2.0 * uDir)) * 0.115;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 1.0 * uDir)) * 0.135;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord))              * 0.130;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 1.0 * uDir)) * 0.135;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 2.0 * uDir)) * 0.115;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 3.0 * uDir)) * 0.085;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 4.0 * uDir)) * 0.055;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 5.0 * uDir)) * 0.030;
            sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 6.0 * uDir)) * 0.015;
            gl_FragColor = sum;
        }
    """

    val COMPOSITE_FRAGMENT_SHADER_PART_1 = """

#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vTexCoord;
uniform samplerExternalOES sOesTexture;
uniform sampler2D sStaticTexture;
uniform sampler2D sBlurTexture;
uniform sampler2D sSoftBlurTexture;
uniform sampler2D sFarBlurTexture;
uniform sampler2D sHomeTexture;
uniform sampler2D sPrevFrameTexture;
uniform sampler2D sHomeBlurTexture;
uniform sampler2D sMetadataTexture;
uniform sampler2D sLyricsTexture;
uniform vec2 uResolution;
uniform vec2 uVideoSize;
uniform vec2 uHomeSize;
uniform mat4 uSTMatrix;
uniform int uMode;
uniform float uTopOffset;
uniform float uLandscapeHorizontal;
uniform float uBlurScale;
uniform float uHomeBlurScale;
uniform float uBgToneBalance;
uniform int uProgressiveFarBlur;
uniform int uForceSquare;
uniform float uCoverExpansion;
uniform float uEdgeSoftness;
uniform float uCoverDim;
uniform int uClockGradient;
uniform int uBottomGradient;
uniform int uTintedGradients;
uniform float uStaticZoom;
uniform float uHomeBlurBrightness;
uniform float uHomeAlpha;
uniform int uHomeUseBlur;
uniform int uHomeBlurStyle;
uniform int uHomeFluidFrosted;
uniform float uCoverFluidMix;
uniform int uLockStaticBgStyle;
uniform int uLockStaticFluidFrosted;
uniform float uHomeFluidTime;
uniform float uLockFluidTime;
uniform vec3 uOrbColor0;
uniform vec3 uOrbColor1;
uniform vec3 uOrbColor2;
uniform vec3 uOrbColor3;
uniform int uHomeUseVideo;
uniform float uTrackFadeAlpha;
uniform int uTrackTransitionStyle;
uniform int uFilmGrainEnabled;
uniform int uGyroParallax;
uniform vec2 uParallaxOffset;
uniform float uParallaxStrength;
uniform int uShowMetadata;
uniform vec2 uMetadataUvBounds;
uniform float uMetadataAlpha;
uniform float uMetadataOffsetY;
uniform int uMetaColorAnimMode;
uniform float uMetaColorTime;
uniform vec3 uMetaColor0;
uniform vec3 uMetaColor1;
uniform vec3 uMetaColor2;
uniform int uShowLyrics;
uniform vec2 uLyricsUvBounds;
uniform float uLyricsAlpha;
uniform int uLyricsColorAnimMode;
uniform float uLyricsColorTime;
uniform vec3 uLyricsColor0;
uniform vec3 uLyricsColor1;
uniform vec3 uLyricsColor2;

const bool STRETCH_1X1_VERTICALLY = false;

float interleavedGradientNoise(vec2 fragCoord) {
vec3 magic = vec3(0.06711056, 0.00583715, 52.9829189);
return fract(magic.z * fract(dot(fragCoord, magic.xy)));
}

vec3 textHsv2rgb(vec3 c) {
    vec3 p = abs(fract(c.xxx + vec3(1.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
    return c.z * mix(vec3(1.0), clamp(p - 1.0, 0.0, 1.0), c.y);
}

vec3 sampleAnimatedTextGradient(vec2 uv, int mode, float t, vec3 c0, vec3 c1, vec3 c2) {
    float wave = uv.x * 0.85 + uv.y * 0.22 - t * 0.32;
    if (mode == 1) {
        return textHsv2rgb(vec3(fract(wave), 0.78, 1.0));
    }
    float phase = fract(wave) * 3.0;
    if (phase < 1.0) {
        return mix(c0, c1, smoothstep(0.0, 1.0, phase));
    } else if (phase < 2.0) {
        return mix(c1, c2, smoothstep(0.0, 1.0, phase - 1.0));
    } else {
        return mix(c2, c0, smoothstep(0.0, 1.0, phase - 2.0));
    }
}

vec4 applyAnimatedTextColor(
    vec4 premultTex,
    vec2 uv,
    int mode,
    float t,
    vec3 c0,
    vec3 c1,
    vec3 c2,
    float alphaLow,
    float alphaHigh
) {
    if (mode == 0 || premultTex.a <= 0.004) return premultTex;
    vec3 straight = clamp(premultTex.rgb / max(premultTex.a, 0.001), 0.0, 1.0);
    float luma = dot(straight, vec3(0.2126, 0.7152, 0.0722));
    float maxC = max(straight.r, max(straight.g, straight.b));
    float minC = min(straight.r, min(straight.g, straight.b));
    float chroma = maxC - minC;
    float aMask = smoothstep(alphaLow, alphaHigh, premultTex.a);
    float lMask = smoothstep(0.54, 0.84, luma);
    float cMask = 1.0 - smoothstep(0.08, 0.24, chroma);
    float glyphMask = aMask * lMask * cMask;
    if (glyphMask <= 0.001) return premultTex;
    vec3 gradCol = sampleAnimatedTextGradient(uv, mode, t, c0, c1, c2);
    vec3 tintedStraight = mix(straight, gradCol * maxC, glyphMask);
    return vec4(tintedStraight * premultTex.a, premultTex.a);
}

float frostHash(vec2 p) {
vec3 p3 = fract(vec3(p.xyx) * 0.1031);
p3 += dot(p3, p3.yzx + vec3(33.33));
return fract((p3.x + p3.y) * p3.z);
}

float frostValueNoise(vec2 p) {
vec2 i = floor(p);
vec2 f = fract(p);
vec2 u = f * f * (vec2(3.0) - 2.0 * f);
float a = frostHash(i);
float b = frostHash(i + vec2(1.0, 0.0));
float c = frostHash(i + vec2(0.0, 1.0));
float d = frostHash(i + vec2(1.0, 1.0));
return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float smootherCurve(float t) {
float c = clamp(t, 0.0, 1.0);
return c * c * c * (c * (c * 6.0 - 15.0) + 10.0);
}

float computeEdgeFadeBand(float baseBand, float maxBand, float softness) {
float s = clamp(softness, 0.0, 1.0);
if (s <= 0.35) {
    return mix(0.002, baseBand, s / 0.35);
}
float t = (s - 0.35) / 0.65;
return mix(baseBand, max(baseBand, maxBand), t);
}

float shapeEdgeBlurMask(float baseMask, float softness) {
if (softness <= 0.351) return baseMask;
float tHigh = clamp((softness - 0.35) / 0.65, 0.0, 1.0);
float shapeExp = mix(1.0, 1.45, tHigh);
return pow(clamp(baseMask, 0.0, 1.0), shapeExp);
}

float edgeBlurMaskStart(float coord, float startEdge, float bandSize) {
float t = clamp((coord - startEdge) / max(bandSize, 0.0001), 0.0, 1.0);
return shapeEdgeBlurMask(1.0 - smootherCurve(t), uEdgeSoftness);
}

float edgeBlurMaskEnd(float coord, float endEdge, float bandSize) {
float t = clamp((endEdge - coord) / max(bandSize, 0.0001), 0.0, 1.0);
return shapeEdgeBlurMask(1.0 - smootherCurve(t), uEdgeSoftness);
}

float stretchMirroredVertical(float rawV) {
if (rawV < 0.0) {
    float d = -rawV;
    return -(0.62 * d + 0.38 * (d / (1.0 + 1.8 * d)));
} else if (rawV > 1.0) {
    float d = rawV - 1.0;
    return 1.0 + (0.62 * d + 0.38 * (d / (1.0 + 1.8 * d)));
}
return rawV;
}

vec2 mirrorCoords(vec2 uv) {
vec2 m = mod(uv, 2.0);
if (m.x < 0.0) m.x += 2.0;
if (m.y < 0.0) m.y += 2.0;
if (m.x > 1.0) m.x = 2.0 - m.x;
if (m.y > 1.0) m.y = 2.0 - m.y;
return clamp(m, vec2(0.004), vec2(0.996));
}

vec3 applySaturationBoost(vec3 rgb, float boost) {
if (boost <= 0.001) return rgb;
float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
return clamp(mix(vec3(luma), rgb, 1.0 + boost), 0.0, 1.0);
}

float colorChroma(vec3 c) {
float mx = max(c.r, max(c.g, c.b));
float mn = min(c.r, min(c.g, c.b));
return mx - mn;
}

vec3 sampleAverageCoverColor() {
return (
    texture2D(sFarBlurTexture, vec2(0.50, 0.50)).rgb +
    texture2D(sFarBlurTexture, vec2(0.25, 0.35)).rgb +
    texture2D(sFarBlurTexture, vec2(0.75, 0.35)).rgb +
    texture2D(sFarBlurTexture, vec2(0.25, 0.65)).rgb +
    texture2D(sFarBlurTexture, vec2(0.75, 0.65)).rgb
) * 0.20;
}

vec3 applyBgToneBalance(vec3 bgRgb, float balance, float strengthScale) {
float s = clamp(strengthScale, 0.0, 1.0);
if (s <= 0.001) return bgRgb;
if (balance < 0.499) {
    float darkFactor = clamp((0.5 - balance) * 2.0, 0.0, 1.0) * s;
    return bgRgb * mix(1.0, 0.28, darkFactor);
} else if (balance > 0.501) {
    float tintFactor = clamp((balance - 0.5) * 2.0, 0.0, 1.0) * s;
    vec3 avgCoverColor = sampleAverageCoverColor();
    return mix(bgRgb, avgCoverColor, tintFactor * 0.87);
}
return bgRgb;
}

vec3 sampleTrueHorizontalEdgeAvg(float edgeV) {
return (
    texture2D(sSoftBlurTexture, vec2(0.08, edgeV)).rgb +
    texture2D(sSoftBlurTexture, vec2(0.28, edgeV)).rgb +
    texture2D(sSoftBlurTexture, vec2(0.50, edgeV)).rgb +
    texture2D(sSoftBlurTexture, vec2(0.72, edgeV)).rgb +
    texture2D(sSoftBlurTexture, vec2(0.92, edgeV)).rgb
) / 5.0;
}

vec3 sampleTrueVerticalEdgeAvg(float edgeU) {
return (
    texture2D(sSoftBlurTexture, vec2(edgeU, 0.08)).rgb +
    texture2D(sSoftBlurTexture, vec2(edgeU, 0.28)).rgb +
    texture2D(sSoftBlurTexture, vec2(edgeU, 0.50)).rgb +
    texture2D(sSoftBlurTexture, vec2(edgeU, 0.72)).rgb +
    texture2D(sSoftBlurTexture, vec2(edgeU, 0.92)).rgb
) / 5.0;
}

vec3 sampleDominantAlbumColor() {
vec3 c0 = texture2D(sFarBlurTexture, vec2(0.50, 0.50)).rgb;
vec3 c1 = texture2D(sFarBlurTexture, vec2(0.25, 0.35)).rgb;
vec3 c2 = texture2D(sFarBlurTexture, vec2(0.75, 0.35)).rgb;
vec3 c3 = texture2D(sFarBlurTexture, vec2(0.25, 0.65)).rgb;
vec3 c4 = texture2D(sFarBlurTexture, vec2(0.75, 0.65)).rgb;

vec3 best = c0;
float bestC = colorChroma(c0);

float ch1 = colorChroma(c1);
if (ch1 > bestC) { best = c1; bestC = ch1; }

float ch2 = colorChroma(c2);
if (ch2 > bestC) { best = c2; bestC = ch2; }

float ch3 = colorChroma(c3);
if (ch3 > bestC) { best = c3; bestC = ch3; }

float ch4 = colorChroma(c4);
if (ch4 > bestC) { best = c4; }

return best;
}

vec3 sampleEdgeMatteTint(float edgeY) {
float trueEdgeV = (edgeY < 0.5) ? 0.025 : 0.975;
vec3 trueEdgeAvg = sampleTrueHorizontalEdgeAvg(trueEdgeV);
float trueEdgeLuma = dot(trueEdgeAvg, vec3(0.2126, 0.7152, 0.0722));
float brightEdgeWeight = smoothstep(0.04, 0.20, trueEdgeLuma);

vec3 farEdgeAvg = (
    texture2D(sFarBlurTexture, vec2(0.20, edgeY)).rgb +
    texture2D(sFarBlurTexture, vec2(0.50, edgeY)).rgb +
    texture2D(sFarBlurTexture, vec2(0.80, edgeY)).rgb
) / 3.0;

vec3 edgeRef = mix(trueEdgeAvg, farEdgeAvg, brightEdgeWeight);
vec3 dominant = sampleDominantAlbumColor();
float domMix = mix(0.08, 0.35, brightEdgeWeight);
vec3 baseTint = mix(edgeRef, dominant, domMix);

vec3 boosted = applySaturationBoost(baseTint, mix(0.14, 0.32, brightEdgeWeight));
float luma = dot(boosted, vec3(0.2126, 0.7152, 0.0722));
float darkCap = max(trueEdgeLuma * 1.15, 0.045);
float targetLuma = min(luma, mix(darkCap, 0.34, brightEdgeWeight));
float scale = (luma > 0.001) ? (targetLuma / luma) * mix(0.75, 0.84, brightEdgeWeight) : 0.0;
return clamp(boosted * scale, 0.0, 1.0);
}

vec3 applyEdgeGradients(vec3 rgb, float screenY) {
vec3 outRgb = rgb;
if (uClockGradient == 1) {
    if (uTintedGradients == 1) {
        float topWash = (1.0 - smoothstep(0.0, 0.40, screenY)) * 0.78;
        outRgb = mix(outRgb, sampleEdgeMatteTint(0.10), topWash);
    } else {
        float clockShadow = (1.0 - smoothstep(0.0, 0.34, screenY)) * 0.42;
        outRgb *= (1.0 - clockShadow);
    }
}
if (uBottomGradient == 1) {
    if (uTintedGradients == 1) {
        float bottomWash = smoothstep(0.78, 1.0, screenY) * 0.78;
        outRgb = mix(outRgb, sampleEdgeMatteTint(0.90), bottomWash);
    } else {
        float bottomShadow = smoothstep(0.85, 1.0, screenY) * 0.42;
        outRgb *= (1.0 - bottomShadow);
    }
}
return outRgb;
}

vec4 sampleSharpMedia(vec2 uv) {
vec2 mUv = mirrorCoords(uv);
if (uMode == 2) {
    vec2 glUv = vec2(mUv.x, 1.0 - mUv.y);
    vec2 transformed = (uSTMatrix * vec4(glUv, 0.0, 1.0)).xy;
    return texture2D(sOesTexture, transformed);
} else {
    return texture2D(sStaticTexture, mUv);
}
}

vec4 blendCoverToBlur(vec4 sharpColor, vec4 softBlur, vec4 silkyBlur, float blurFactor) {
if (blurFactor <= 0.001) return sharpColor;
if (blurFactor >= 0.999) return silkyBlur;
vec4 ab = mix(sharpColor, softBlur, blurFactor);
vec4 bc = mix(softBlur, silkyBlur, blurFactor);
return mix(ab, bc, blurFactor);
}

vec4 sampleSilkyBlur(vec2 uv) {
vec2 s = vec2(0.018, 0.014) * uBlurScale;
vec4 sum = texture2D(sBlurTexture, mirrorCoords(uv)) * 0.28;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( s.x,  0.0))) * 0.11;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2(-s.x,  0.0))) * 0.11;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( 0.0,  s.y))) * 0.11;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( 0.0, -s.y))) * 0.11;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( s.x,  s.y))) * 0.07;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2(-s.x,  s.y))) * 0.07;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( s.x, -s.y))) * 0.07;
sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2(-s.x, -s.y))) * 0.07;
return sum;
}

vec4 sampleHomeSilkyBlur(vec2 uv) {
vec2 s = vec2(0.018, 0.014) * uHomeBlurScale;
vec4 sum = texture2D(sHomeBlurTexture, mirrorCoords(uv)) * 0.28;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( s.x,  0.0))) * 0.11;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2(-s.x,  0.0))) * 0.11;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( 0.0,  s.y))) * 0.11;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( 0.0, -s.y))) * 0.11;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( s.x,  s.y))) * 0.07;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2(-s.x,  s.y))) * 0.07;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( s.x, -s.y))) * 0.07;
sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2(-s.x, -s.y))) * 0.07;
return sum;
}

vec4 sampleHomeDiffusion(vec2 uv, float screenY) {
float frostBevel = 0.0;
float frostFine = 0.0;
vec2 sampleUv = uv;
if (uHomeFluidFrosted == 1) {
    vec2 frostCoord = gl_FragCoord.xy * 0.40;
    float h0 = frostValueNoise(frostCoord);
    float hx = frostValueNoise(frostCoord + vec2(0.85, 0.0));
    float hy = frostValueNoise(frostCoord + vec2(0.0, 0.85));
    vec2 frostNormal = vec2(hx - h0, hy - h0);
    frostBevel = (h0 - hx) * 0.707 + (h0 - hy) * 0.707;
    frostFine = frostValueNoise(gl_FragCoord.xy * 0.76 + vec2(19.3, 41.7)) - 0.5;
    sampleUv = uv + frostNormal * 0.045;
}
vec2 s1 = vec2(0.045, 0.035) * uHomeBlurScale;
vec2 s2 = vec2(0.095, 0.075) * uHomeBlurScale;
vec4 sum = sampleHomeSilkyBlur(sampleUv) * 0.24;
sum += sampleHomeSilkyBlur(sampleUv + vec2( s1.x,  0.0)) * 0.10;
sum += sampleHomeSilkyBlur(sampleUv + vec2(-s1.x,  0.0)) * 0.10;
sum += sampleHomeSilkyBlur(sampleUv + vec2( 0.0,  s1.y)) * 0.10;
sum += sampleHomeSilkyBlur(sampleUv + vec2( 0.0, -s1.y)) * 0.10;
sum += sampleHomeSilkyBlur(sampleUv + vec2( s2.x,  s2.y)) * 0.09;
sum += sampleHomeSilkyBlur(sampleUv + vec2(-s2.x,  s2.y)) * 0.09;
sum += sampleHomeSilkyBlur(sampleUv + vec2( s2.x, -s2.y)) * 0.09;
sum += sampleHomeSilkyBlur(sampleUv + vec2(-s2.x, -s2.y)) * 0.09;
vec3 outRgb = applyBgToneBalance(sum.rgb, uBgToneBalance, 1.0);
vec3 litRgb = outRgb * uHomeBlurBrightness;
if (uHomeFluidFrosted == 1) {
    // Mesmo vidro fosco acetinado puro do modo Fluido (média 0.0: zero película branca)
    float finePx = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
    float facetRelief = frostBevel * 0.85 + frostFine * 0.35;
    litRgb = litRgb * (1.0 + facetRelief * 0.24)
           + vec3(frostBevel * 0.052 + frostFine * 0.034 + finePx * 0.020);
}
return vec4(clamp(litRgb, 0.0, 1.0), 1.0);
}

vec3 sampleLockFluidBase(
vec2 sampleUv,
float blurScale,
float frostSpreadBoost,
int frosted
) {
vec2 s = vec2(0.012, 0.010) * blurScale * frostSpreadBoost;
vec3 blurRgb = (
    texture2D(sBlurTexture, sampleUv).rgb * 0.56 +
    texture2D(sBlurTexture, mirrorCoords(sampleUv + vec2( s.x,  s.y))).rgb * 0.22 +
    texture2D(sBlurTexture, mirrorCoords(sampleUv + vec2(-s.x, -s.y))).rgb * 0.22
);
float lowBlurMix = (1.0 - smoothstep(0.10, 0.55, blurScale)) * 0.60;
if (lowBlurMix > 0.001) {
    vec3 softRgb = texture2D(sSoftBlurTexture, sampleUv).rgb;
    blurRgb = mix(blurRgb, softRgb, lowBlurMix);
}
float farWeight = (0.16 + ((frosted == 1) ? 0.08 : 0.0)) * smoothstep(0.15, 1.0, blurScale);
if (farWeight > 0.001) {
    vec3 farRgb = texture2D(sFarBlurTexture, sampleUv).rgb;
    blurRgb = mix(blurRgb, farRgb, farWeight);
}
return blurRgb;
}

vec3 sampleFluidRgbCore(
vec2 uv,
float screenY,
sampler2D detailBlurTex,
float blurScale,
vec2 frostRefract,
float frostSpreadBoost,
float fluidTime,
int frosted,
int isLockFluid
) {
float screenAspect = uResolution.x / max(uResolution.y, 1.0);
vec2 p = uv - vec2(0.5);
vec2 aspectScale = (screenAspect < 1.0)
    ? vec2(screenAspect, 1.0)
    : vec2(1.0, 1.0 / max(screenAspect, 0.001));
vec2 pIso = p * aspectScale;

float t = fluidTime;
// Distorção orgânica assíncrona (harmônicos defasados, sem repetição mecânica)
vec2 warp = vec2(
    sin(pIso.y * 3.1 + t * 0.42) * 0.075 + cos(pIso.x * 2.4 - t * 0.29) * 0.050,
    cos(pIso.x * 3.3 - t * 0.37) * 0.075 + sin(pIso.y * 2.6 + t * 0.25) * 0.050
);

vec2 paraA = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.022, 0.022) * uParallaxStrength) : vec2(0.0);
vec2 paraB = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.044, 0.044) * uParallaxStrength) : vec2(0.0);

// Camada A (rotação horária lenta)
float angleA = t * 0.14;
float cA = cos(angleA);
float sA = sin(angleA);
vec2 rotA = mat2(cA, -sA, sA, cA) * (pIso + warp);
vec2 uvA = mirrorCoords(rotA * 0.92 + vec2(0.5) + paraA + frostRefract * 0.55);

// Camada B (rotação anti-horária + zoom suave 0.82 + órbita circular)
float angleB = -t * 0.21;
float cB = cos(angleB);
float sB = sin(angleB);
vec2 orbitB = vec2(cos(t * 0.19), sin(t * 0.17)) * 0.09;
vec2 rotB = mat2(cB, -sB, sB, cB) * (pIso - warp * 0.75);
vec2 uvB = mirrorCoords(rotB * 0.82 + vec2(0.5) + orbitB + paraB + frostRefract);

vec3 colA;
vec3 colB;
if (isLockFluid == 1) {
    colA = sampleLockFluidBase(uvA, blurScale, frostSpreadBoost, frosted);
    colB = sampleLockFluidBase(uvB, blurScale, frostSpreadBoost, frosted);
} else {
    colA = texture2D(sFarBlurTexture, uvA).rgb;
    vec2 bSpread = vec2(0.032, 0.026) * blurScale * frostSpreadBoost;
    colB = (
        texture2D(detailBlurTex, uvB).rgb * 0.50 +
        texture2D(detailBlurTex, mirrorCoords(uvB + vec2( bSpread.x,  bSpread.y))).rgb * 0.25 +
        texture2D(detailBlurTex, mirrorCoords(uvB + vec2(-bSpread.x, -bSpread.y))).rgb * 0.25
    );
}

// Máscara espacial ondulante para fundir e revelar cores secundárias da capa
float waveField = sin(pIso.x * 3.8 + t * 0.34 + warp.y * 5.0)
                * cos(pIso.y * 3.4 - t * 0.28 + warp.x * 5.0);
float mixWeight = smoothstep(-0.65, 0.65, waveField);
vec3 fluidRgb = mix(colA, colB, 0.28 + 0.54 * mixWeight);

// 5ª amostra leve (mancha secundária em contra-órbita para riqueza tonal)
vec2 uvC = mirrorCoords(rotA * 0.72 + vec2(0.5) - orbitB * 1.15 + paraA + frostRefract * 0.55);
vec3 colC = (isLockFluid == 1)
    ? sampleLockFluidBase(uvC, blurScale, frostSpreadBoost, frosted)
    : texture2D(sFarBlurTexture, uvC).rgb;
float accentWave = smoothstep(-0.25, 0.75, sin(pIso.y * 2.9 - t * 0.23 + pIso.x * 2.1));
fluidRgb = mix(fluidRgb, colC, accentWave * 0.22);

// Boost controlado de saturação (+30%) e curva suave de contraste estilo Apple Music
fluidRgb = applySaturationBoost(fluidRgb, 0.30);
vec3 contrasted = fluidRgb * fluidRgb * (3.0 - 2.0 * fluidRgb);
return mix(fluidRgb, contrasted, 0.32);
}

vec3 sampleDiffuseSpinCore(
vec2 uv,
float screenY,
sampler2D detailBlurTex,
float blurScale,
vec2 frostRefract,
float frostSpreadBoost,
float fluidTime,
int frosted,
int isLockFluid
) {
float screenAspect = uResolution.x / max(uResolution.y, 1.0);
vec2 aspectScale = (screenAspect < 1.0)
    ? vec2(screenAspect, 1.0)
    : vec2(1.0, 1.0 / max(screenAspect, 0.001));
vec2 pIso = (uv - vec2(0.5)) * aspectScale;

float t = fluidTime;
float spinAngle = t * 0.22;
float cS = cos(spinAngle);
float sS = sin(spinAngle);
float breatheScale = 0.78 + 0.04 * sin(t * 0.35);
vec2 paraA = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.024, 0.024) * uParallaxStrength) : vec2(0.0);
vec2 paraB = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.042, 0.042) * uParallaxStrength) : vec2(0.0);

vec2 rotDetail = mat2(cS, -sS, sS, cS) * pIso;
vec2 uvDetail = mirrorCoords(rotDetail * breatheScale + vec2(0.5) + paraB + frostRefract);

float farAngle = -t * 0.11;
float cF = cos(farAngle);
float sF = sin(farAngle);
vec2 rotFar = mat2(cF, -sF, sF, cF) * pIso;
vec2 uvFar = mirrorCoords(rotFar * 0.90 + vec2(0.5) + paraA + frostRefract * 0.55);

vec3 detailRgb;
vec3 farRgb;
float radialBlend = smoothstep(0.10, 0.72, length(pIso));
vec3 outRgb;
if (isLockFluid == 1) {
    detailRgb = sampleLockFluidBase(uvDetail, blurScale, frostSpreadBoost, frosted);
    farRgb = sampleLockFluidBase(uvFar, blurScale, frostSpreadBoost, frosted);
    outRgb = mix(detailRgb, farRgb, 0.24 + 0.32 * radialBlend);
} else {
    vec2 spread = vec2(0.026, 0.022) * blurScale * frostSpreadBoost;
    detailRgb = (
        texture2D(detailBlurTex, uvDetail).rgb * 0.52 +
        texture2D(detailBlurTex, mirrorCoords(uvDetail + vec2( spread.x,  spread.y))).rgb * 0.24 +
        texture2D(detailBlurTex, mirrorCoords(uvDetail + vec2(-spread.x, -spread.y))).rgb * 0.24
    );
    farRgb = texture2D(sFarBlurTexture, uvFar).rgb;
    outRgb = mix(detailRgb, farRgb, 0.26 + 0.36 * radialBlend);
}

outRgb = applySaturationBoost(outRgb, 0.28);
vec3 contrasted = outRgb * outRgb * (3.0 - 2.0 * outRgb);
return mix(outRgb, contrasted, 0.28);
}

vec3 sampleAuroraRadialCore(
vec2 uv,
float screenY,
vec2 coverCenterScreen,
sampler2D detailBlurTex,
float blurScale,
vec2 frostRefract,
float frostSpreadBoost,
float fluidTime,
int frosted,
int isLockFluid
) {
float screenAspect = uResolution.x / max(uResolution.y, 1.0);
vec2 aspectScale = (screenAspect < 1.0)
    ? vec2(screenAspect, 1.0)
    : vec2(1.0, 1.0 / max(screenAspect, 0.001));
vec2 dVec = (uv - coverCenterScreen) * aspectScale;
float dist = length(dVec);
vec2 dir = (dist > 0.0001) ? (dVec / dist) : vec2(0.0, 1.0);

float t = fluidTime;
float ringWave = sin(dist * 7.0 - t * 0.85);
float ringMask = 0.5 + 0.5 * ringWave;
float secondWave = 0.5 + 0.5 * cos(dist * 4.2 - t * 0.52 + atan(dir.y, dir.x));

vec2 paraA = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.022, 0.022) * uParallaxStrength) : vec2(0.0);
vec2 paraB = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.040, 0.040) * uParallaxStrength) : vec2(0.0);

vec2 radialShift = (dir / max(aspectScale, vec2(0.001))) * (ringWave * 0.048);
vec2 uvFar = mirrorCoords(uv + radialShift * 0.70 + paraA + frostRefract * 0.55);

float slowRot = t * 0.10;
float cR = cos(slowRot);
float sR = sin(slowRot);
vec2 rotP = mat2(cR, -sR, sR, cR) * dVec;
vec2 uvDetail = mirrorCoords(rotP * 0.85 + vec2(0.5) + radialShift + paraB + frostRefract);

vec3 colFar;
vec3 colDetail;
if (isLockFluid == 1) {
    colFar = sampleLockFluidBase(uvFar, blurScale, frostSpreadBoost, frosted);
    colDetail = sampleLockFluidBase(uvDetail, blurScale, frostSpreadBoost, frosted);
} else {
    colFar = texture2D(sFarBlurTexture, uvFar).rgb;
    vec2 spread = vec2(0.028, 0.024) * blurScale * frostSpreadBoost;
    colDetail = (
        texture2D(detailBlurTex, uvDetail).rgb * 0.50 +
        texture2D(detailBlurTex, mirrorCoords(uvDetail + vec2( spread.x,  spread.y))).rgb * 0.25 +
        texture2D(detailBlurTex, mirrorCoords(uvDetail + vec2(-spread.x, -spread.y))).rgb * 0.25
    );
}

vec3 auroraRgb = mix(colFar, colDetail, 0.28 + 0.54 * ringMask);
vec3 haloBoost = applySaturationBoost(colDetail, 0.42);
float crest = smoothstep(0.45, 0.98, ringMask) * (0.45 + 0.55 * secondWave) * exp(-dist * 1.15);
auroraRgb = mix(auroraRgb, haloBoost, crest * 0.36);

auroraRgb = applySaturationBoost(auroraRgb, 0.32);
vec3 contrasted = auroraRgb * auroraRgb * (3.0 - 2.0 * auroraRgb);
return mix(auroraRgb, contrasted, 0.30);
}

vec3 blendScreenOrb(vec3 baseRgb, vec2 pIso, vec2 centerIso, float radius, vec3 orbColor, float alpha) {
float d = length(pIso - centerIso);
float q = clamp(1.0 - d / max(radius, 0.001), 0.0, 1.0);
float falloff = q * q * (3.0 - 2.0 * q);
vec3 src = clamp(orbColor * (falloff * alpha), 0.0, 1.0);
return vec3(1.0) - (vec3(1.0) - baseRgb) * (vec3(1.0) - src);
}

vec3 samplePulsingOrbsCore(
vec2 uv,
float screenY,
vec2 frostRefract,
float fluidTime
) {
float screenAspect = uResolution.x / max(uResolution.y, 1.0);
vec2 aspectScale = (screenAspect < 1.0)
    ? vec2(screenAspect, 1.0)
    : vec2(1.0, 1.0 / max(screenAspect, 0.001));
vec2 para = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.038, 0.038) * uParallaxStrength) : vec2(0.0);
vec2 pIso = ((uv + para + frostRefract) - vec2(0.5)) * aspectScale;

float t = fluidTime;

// Deriva contínua assíncrona nos 4 quadrantes (ciclos ~20s / 27s / 34s / 15s)
vec2 q0 = vec2(-0.24, -0.26) * aspectScale;
vec2 q1 = vec2( 0.24, -0.24) * aspectScale;
vec2 q2 = vec2(-0.22,  0.26) * aspectScale;
vec2 q3 = vec2( 0.25,  0.25) * aspectScale;

vec2 d0 = vec2(sin(t * 0.31416), cos(t * 0.31416 * 0.77 + 0.6)) * (0.095 * aspectScale);
vec2 d1 = vec2(cos(t * 0.23271 + 1.1), sin(t * 0.23271 * 0.83)) * (0.105 * aspectScale);
vec2 d2 = vec2(sin(t * 0.18480 + 2.3), cos(t * 0.18480 * 0.91 + 0.4)) * (0.100 * aspectScale);
vec2 d3 = vec2(cos(t * 0.41888 + 3.5), sin(t * 0.41888 * 0.71 + 1.2)) * (0.090 * aspectScale);

// Pulso rítmico orgânico por quadrante (curva quadrática x * x)
float w0 = 0.5 + 0.5 * sin(t * 1.15 + 0.35 * sin(t * 0.47));
float w1 = 0.5 + 0.5 * sin(t * 0.93 + 1.55 + 0.35 * cos(t * 0.39));
float w2 = 0.5 + 0.5 * sin(t * 1.32 + 2.85 + 0.30 * sin(t * 0.53));
float w3 = 0.5 + 0.5 * sin(t * 1.04 + 4.20 + 0.35 * cos(t * 0.43));
float p0 = w0 * w0;
float p1 = w1 * w1;
float p2 = w2 * w2;
float p3 = w3 * w3;

// Nudge posicional (~2%) em direções opostas por quadrante
vec2 c0 = q0 + d0 + vec2(-0.020, -0.018) * p0;
vec2 c1 = q1 + d1 + vec2( 0.020, -0.018) * p1;
vec2 c2 = q2 + d2 + vec2(-0.018,  0.020) * p2;
vec2 c3 = q3 + d3 + vec2( 0.018,  0.020) * p3;

float r0 = 0.48 * (1.0 + p0 * 0.22);
float r1 = 0.48 * (1.0 + p1 * 0.22);
float r2 = 0.48 * (1.0 + p2 * 0.22);
float r3 = 0.48 * (1.0 + p3 * 0.22);

float a0 = min(0.68 + p0 * 0.20, 0.94);
float a1 = min(0.68 + p1 * 0.20, 0.94);
float a2 = min(0.68 + p2 * 0.20, 0.94);
float a3 = min(0.68 + p3 * 0.20, 0.94);

// Base OLED #050506 composta em Screen Blend
vec3 col = vec3(0.020, 0.020, 0.024);
col = blendScreenOrb(col, pIso, c0, r0, uOrbColor0, a0);
col = blendScreenOrb(col, pIso, c1, r1, uOrbColor1, a1);
col = blendScreenOrb(col, pIso, c2, r2, uOrbColor2, a2);
col = blendScreenOrb(col, pIso, c3, r3, uOrbColor3, a3);

// Vinheta central sutil (0.16)
float centerDist = length(pIso);
float centerVignette = 1.0 - 0.16 * (1.0 - smoothstep(0.0, 0.55, centerDist));
col *= centerVignette;

return clamp(col, 0.0, 1.0);
}

vec3 sampleFluidRgb(
vec2 uv,
float screenY,
vec2 coverCenterScreen,
int bgStyle,
sampler2D detailBlurTex,
float blurScale,
int frosted,
float frostMask,
float fluidTime,
float brightness,
int isLockFluid
) {
float frostBevel = 0.0;
float frostFine = 0.0;
vec2 frostRefract = vec2(0.0);
float frostSpreadBoost = 1.0;
float fm = clamp(frostMask, 0.0, 1.0);
if (frosted == 1 && fm > 0.001) {
    vec2 frostCoord = gl_FragCoord.xy * 0.40;
    float h0 = frostValueNoise(frostCoord);
    float hx = frostValueNoise(frostCoord + vec2(0.85, 0.0));
    float hy = frostValueNoise(frostCoord + vec2(0.0, 0.85));
    vec2 frostNormal = vec2(hx - h0, hy - h0);
    frostBevel = (h0 - hx) * 0.707 + (h0 - hy) * 0.707;
    frostFine = frostValueNoise(gl_FragCoord.xy * 0.76 + vec2(19.3, 41.7)) - 0.5;
    float refractScale = (isLockFluid == 1) ? 0.032 : 0.045;
    float spreadBoostMax = (isLockFluid == 1) ? 1.22 : 1.45;
    frostRefract = frostNormal * (refractScale * fm);
    frostSpreadBoost = mix(1.0, spreadBoostMax, fm);
}

vec3 fluidRgb;
if (bgStyle == 1) {
    fluidRgb = sampleDiffuseSpinCore(
        uv,
        screenY,
        detailBlurTex,
        blurScale,
        frostRefract,
        frostSpreadBoost,
        fluidTime,
        frosted,
        isLockFluid
    );
} else if (bgStyle == 2) {
    fluidRgb = sampleAuroraRadialCore(
        uv,
        screenY,
        coverCenterScreen,
        detailBlurTex,
        blurScale,
        frostRefract,
        frostSpreadBoost,
        fluidTime,
        frosted,
        isLockFluid
    );
} else if (bgStyle == 3) {
    fluidRgb = samplePulsingOrbsCore(
        uv,
        screenY,
        frostRefract,
        fluidTime
    );
} else {
    fluidRgb = sampleFluidRgbCore(
        uv,
        screenY,
        detailBlurTex,
        blurScale,
        frostRefract,
        frostSpreadBoost,
        fluidTime,
        frosted,
        isLockFluid
    );
}

if (isLockFluid == 0) {
    fluidRgb = applyBgToneBalance(fluidRgb, uBgToneBalance, 1.0);
}
vec3 litRgb = fluidRgb * brightness;
if (frosted == 1 && fm > 0.001) {
    // Vidro fosco acetinado puro (média 0.0: zero película branca), escalado por frostMask
    float finePx = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
    float facetRelief = frostBevel * 0.85 + frostFine * 0.35;
    litRgb = litRgb * (1.0 + facetRelief * (0.24 * fm))
           + vec3((frostBevel * 0.052 + frostFine * 0.034 + finePx * 0.020) * fm);
}

return clamp(litRgb, 0.0, 1.0);
}

vec4 sampleSharpenedStatic(sampler2D tex, vec2 texSize, float screenY) {
float imgAspect = texSize.x / max(texSize.y, 1.0);
float screenAspect = uResolution.x / max(uResolution.y, 1.0);
vec2 uv = vec2(vTexCoord.x, screenY);

if (screenAspect > imgAspect) {
    float scaleY = imgAspect / screenAspect;
    uv.y = (uv.y - 0.5) * scaleY + 0.5;
} else {
    float scaleX = screenAspect / imgAspect;
    uv.x = (uv.x - 0.5) * scaleX + 0.5;
}

vec2 texel = vec2(1.0 / max(uResolution.x, 1080.0), 1.0 / max(uResolution.y, 2400.0));
vec4 center = texture2D(tex, uv);
vec4 top    = texture2D(tex, uv + vec2(0.0, -texel.y));
vec4 bottom = texture2D(tex, uv + vec2(0.0,  texel.y));
vec4 left   = texture2D(tex, uv + vec2(-texel.x, 0.0));
vec4 right  = texture2D(tex, uv + vec2( texel.x, 0.0));

vec4 neighbors = (top + bottom + left + right) * 0.25;
vec4 sharpened = center + (center - neighbors) * 0.45;
return clamp(sharpened, 0.0, 1.0);
}

vec4 sampleOesCenterCrop(vec2 videoSize, float screenY) {
float imgAspect = videoSize.x / max(videoSize.y, 1.0);
float screenAspect = uResolution.x / max(uResolution.y, 1.0);
vec2 uv = vec2(vTexCoord.x, screenY);

if (screenAspect > imgAspect) {
    float scaleY = imgAspect / screenAspect;
    uv.y = (uv.y - 0.5) * scaleY + 0.5;
} else {
    float scaleX = screenAspect / imgAspect;
    uv.x = (uv.x - 0.5) * scaleX + 0.5;
}

vec2 glUv = vec2(clamp(uv.x, 0.0, 1.0), 1.0 - clamp(uv.y, 0.0, 1.0));
vec2 transformed = (uSTMatrix * vec4(glUv, 0.0, 1.0)).xy;
return texture2D(sOesTexture, transformed);
}

vec4 computeHomeLayerColor(float screenY) {
if (uHomeUseBlur == 1) {
    if (uHomeBlurStyle >= 1) {
        vec3 homeAnimatedRgb = sampleFluidRgb(
            vec2(vTexCoord.x, screenY),
            screenY,
            vec2(0.5, 0.5),
            uHomeBlurStyle - 1,
            sHomeBlurTexture,
            uHomeBlurScale,
            uHomeFluidFrosted,
            1.0,
            uHomeFluidTime,
            uHomeBlurBrightness,
            0
        );
        return vec4(homeAnimatedRgb, 1.0);
    }
    float mediaAspect = uVideoSize.x / max(uVideoSize.y, 1.0);
    float screenAspect = uResolution.x / max(uResolution.y, 1.0);
    vec2 homeBlurUv = vec2(vTexCoord.x, screenY);

    if (screenAspect < mediaAspect) {
        float scaleX = screenAspect / mediaAspect;
        homeBlurUv.x = (homeBlurUv.x - 0.5) * scaleX + 0.5;
    } else {
        float scaleY = mediaAspect / screenAspect;
        homeBlurUv.y = (homeBlurUv.y - 0.5) * scaleY + 0.5;
    }
    if (uGyroParallax == 1) {
        homeBlurUv += uParallaxOffset * vec2(0.036, 0.036) * uParallaxStrength;
    }

    return sampleHomeDiffusion(homeBlurUv, screenY);
} else if (uHomeUseVideo == 1) {
    return sampleOesCenterCrop(uVideoSize, screenY);
} else {
    return sampleSharpenedStatic(sHomeTexture, uHomeSize, screenY);
}
}
""".trimIndent()

    val COMPOSITE_FRAGMENT_SHADER_PART_2 = """

vec2 getCoverCenterGlUv() {
if (uHomeAlpha >= 0.999 || uMode == 0 || uMode == 3) {
    return vec2(0.5, 0.5);
}
if (uResolution.x > uResolution.y) {
    float screenAspect = uResolution.x / max(uResolution.y, 1.0);
    float coverWidthRatio = clamp(1.0 / max(screenAspect, 0.001), 0.1, 1.0);
    float leftOffset = clamp((1.0 - coverWidthRatio) * uLandscapeHorizontal, 0.0, max(1.0 - coverWidthRatio, 0.0));
    return vec2(leftOffset + coverWidthRatio * 0.5, 0.5);
} else {
    float baseBoxAspect = (uForceSquare == 1) ? 1.0 : (3.0 / 4.0);
    float minHeightRatio = (uForceSquare == 1) ? 0.38 : 0.45;
    float baseHeightRatio = clamp((uResolution.x / baseBoxAspect) / max(uResolution.y, 1.0), minHeightRatio, 0.68);
    float targetHeightRatio = mix(baseHeightRatio, 0.95, uCoverExpansion);
    float topOffset = clamp(mix(uTopOffset, 0.025, uCoverExpansion), 0.0, max(1.0 - targetHeightRatio, 0.0));
    float centerScreenY = topOffset + targetHeightRatio * 0.5;
    float centerGlY = 1.0 - centerScreenY;
    return vec2(0.5, centerGlY);
}
}

vec4 applyTrackTransition(vec4 prevColor, vec4 finalColor, vec2 uv, float t) {
float tc = clamp(t, 0.0, 1.0);
float e = smoothstep(0.0, 1.0, tc);
float peak = sin(tc * 3.14159265);
float aspect = uResolution.x / max(uResolution.y, 1.0);
vec2 aspectScale = (aspect < 1.0)
    ? vec2(aspect, 1.0)
    : vec2(1.0, 1.0 / max(aspect, 0.001));

if (uTrackTransitionStyle == 1) {
    // 1 — Blur Dissolve: blur leve de 5 amostras em cruz sobre sPrevFrameTexture
    float r = peak * 0.016;
    vec2 d = vec2(r, r * aspect);
    vec4 blurredPrev = prevColor * 0.36
        + texture2D(sPrevFrameTexture, clamp(uv + vec2( d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
        + texture2D(sPrevFrameTexture, clamp(uv + vec2(-d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
        + texture2D(sPrevFrameTexture, clamp(uv + vec2(0.0,  d.y), vec2(0.002), vec2(0.998))) * 0.16
        + texture2D(sPrevFrameTexture, clamp(uv + vec2(0.0, -d.y), vec2(0.002), vec2(0.998))) * 0.16;
    return mix(blurredPrev, finalColor, e);
} else if (uTrackTransitionStyle == 2) {
    // 2 — Scale / Slide Suave: recuo de escala (1.0 + 0.035 * e) + deslocamento vertical (+0.014 * e)
    float prevScale = 1.0 + 0.035 * e;
    vec2 prevUv = (uv - vec2(0.5)) / prevScale + vec2(0.5) + vec2(0.0, 0.014 * e);
    vec4 shiftedPrev = texture2D(sPrevFrameTexture, clamp(prevUv, vec2(0.002), vec2(0.998)));
    return mix(shiftedPrev, finalColor, e);
} else if (uTrackTransitionStyle == 3) {
    // 3 — Fusão Orgânica (Apple Music AutoMix): 2 oitavas de frostValueNoise + luminância + micro-refração líquida
    vec2 pOrg = (uv - vec2(0.5)) * aspectScale;
    float n1 = frostValueNoise(pOrg * 2.8 + vec2(1.7, 3.1));
    float n2 = frostValueNoise(pOrg * 5.6 + vec2(7.3, 2.9));
    float organicField = n1 * 0.65 + n2 * 0.35;

    float prevLuma = dot(prevColor.rgb, vec3(0.2126, 0.7152, 0.0722));
    float nextLuma = dot(finalColor.rgb, vec3(0.2126, 0.7152, 0.0722));
    float dissolveOrder = clamp(organicField * 0.56 + prevLuma * 0.32 + (1.0 - nextLuma) * 0.12, 0.0, 1.0);

    float edgeSoft = 0.28;
    float sweep = tc * (1.0 + 2.0 * edgeSoft) - edgeSoft;
    float mask = smoothstep(dissolveOrder - edgeSoft, dissolveOrder + edgeSoft, sweep);

    float nx = frostValueNoise(pOrg * 2.8 + vec2(1.95, 3.1));
    float ny = frostValueNoise(pOrg * 2.8 + vec2(1.7, 3.35));
    vec2 flowGrad = vec2(nx - n1, ny - n1);
    float bandPeak = peak * (4.0 * mask * (1.0 - mask) * 0.65 + 0.35);
    vec2 liquidUv = clamp(uv + flowGrad * (0.042 * bandPeak), vec2(0.002), vec2(0.998));
    vec4 prevLiquid = texture2D(sPrevFrameTexture, liquidUv);
    return mix(prevLiquid, finalColor, mask);
} else if (uTrackTransitionStyle == 4) {
    // 4 — Expansão Radial (Iris Bloom): círculo corrigido pelo aspect ratio a partir do centro da capa + brilho óptico
    vec2 center = getCoverCenterGlUv();
    float dist = length((uv - center) * aspectScale);
    float feather = 0.22;
    float radius = mix(-feather, 1.35, e);
    float mask = 1.0 - smoothstep(radius - feather, radius + feather, dist);
    float dRing = (dist - radius) / 0.11;
    float ringGlow = exp(-dRing * dRing) * peak * 0.14;
    vec3 outRgb = mix(prevColor.rgb, finalColor.rgb, mask) + vec3(ringGlow);
    return vec4(clamp(outRgb, 0.0, 1.0), 1.0);
} else if (uTrackTransitionStyle == 5) {
    // 5 — Varredura de Prisma (Light Sweep): faixa diagonal com micro-aberração cromática R/G/B e realce especular
    float diag = uv.x * 0.65 + (1.0 - uv.y) * 0.35;
    float sweepPos = mix(-0.22, 1.22, e);
    float feather = 0.18;
    float mask = 1.0 - smoothstep(sweepPos - feather, sweepPos + feather, diag);
    float dSweep = (diag - sweepPos) / 0.10;
    float band = exp(-dSweep * dSweep) * peak;

    vec2 chromaShift = vec2(0.65, -0.35) * (0.015 * band);
    float pr = texture2D(sPrevFrameTexture, clamp(uv + chromaShift, vec2(0.002), vec2(0.998))).r;
    float pg = prevColor.g;
    float pb = texture2D(sPrevFrameTexture, clamp(uv - chromaShift, vec2(0.002), vec2(0.998))).b;
    vec3 prismaPrev = vec3(pr, pg, pb);
    vec3 specular = vec3(1.0, 0.96, 0.92) * (band * 0.16);
    vec3 outRgb = mix(prismaPrev, finalColor.rgb, mask) + specular;
    return vec4(clamp(outRgb, 0.0, 1.0), 1.0);
} else if (uTrackTransitionStyle == 6) {
    // 6 — Rack Focus (Foco de Lente): quadro anterior avança (1.0 -> 1.055) desfocando progressivamente para finalColor nítido
    float zoomScale = 1.0 + 0.055 * e;
    vec2 zUv = clamp((uv - vec2(0.5)) / zoomScale + vec2(0.5), vec2(0.002), vec2(0.998));
    float blurOut = e * 0.018;
    vec2 d = vec2(blurOut, blurOut * aspect);
    vec4 prevBlur = texture2D(sPrevFrameTexture, zUv) * 0.36
        + texture2D(sPrevFrameTexture, clamp(zUv + vec2( d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
        + texture2D(sPrevFrameTexture, clamp(zUv + vec2(-d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
        + texture2D(sPrevFrameTexture, clamp(zUv + vec2(0.0,  d.y), vec2(0.002), vec2(0.998))) * 0.16
        + texture2D(sPrevFrameTexture, clamp(zUv + vec2(0.0, -d.y), vec2(0.002), vec2(0.998))) * 0.16;
    return mix(prevBlur, finalColor, e);
} else if (uTrackTransitionStyle == 7) {
    // 7 — Ondulação Líquida (Ripple): onda radial concêntrica amortecida a partir do centro da capa
    vec2 center = getCoverCenterGlUv();
    vec2 dVec = (uv - center) * aspectScale;
    float dist = length(dVec);
    vec2 dir = (dist > 0.0001) ? (dVec / dist) : vec2(0.0);
    float wave = sin(dist * 26.0 - tc * 14.0) * peak * exp(-dist * 2.4) * 0.024;
    vec2 rippleOffset = (dir / max(aspectScale, vec2(0.001))) * wave;
    vec4 prevRippled = texture2D(sPrevFrameTexture, clamp(uv + rippleOffset, vec2(0.002), vec2(0.998)));
    float reveal = smoothstep(0.0, 1.0, clamp(e * 1.35 - dist * 0.30, 0.0, 1.0));
    return mix(prevRippled, finalColor, reveal);
} else {
    // 0 — Fade Clássico
    return mix(prevColor, finalColor, e);
}
}

void main() {
float screenY = 1.0 - vTexCoord.y;
vec4 finalColor;
float ditherMask = 0.0;
float grainMask = 0.0;

if (uHomeAlpha >= 0.999) {
    finalColor = computeHomeLayerColor(screenY);
    ditherMask = (uHomeUseBlur == 1) ? 1.0 : 0.0;
    grainMask = (uHomeUseBlur == 1 && uHomeFluidFrosted == 0) ? 1.0 : 0.0;
} else {
    vec4 lockColor;
    float lockDither = 0.0;
    float lockGrain = 0.0;
    if (uMode == 0) {
        lockColor = sampleSharpenedStatic(sStaticTexture, uVideoSize, screenY);
    } else if (uMode == 3) {
        lockColor = sampleOesCenterCrop(uVideoSize, screenY);
    } else if (uResolution.x > uResolution.y) {
        // MODO PAISAGEM / TABLET: altura fixa em 100%, enquadramento SEMPRE 1:1 e blur espelhado nas laterais
        float screenAspect = uResolution.x / max(uResolution.y, 1.0);
        float targetBoxAspect = 1.0;
        float coverWidthRatio = clamp(targetBoxAspect / max(screenAspect, 0.001), 0.1, 1.0);

        float parallaxBoxX = (uGyroParallax == 1) ? (uParallaxOffset.x * 0.005 * uParallaxStrength) : 0.0;
        float leftOffset = clamp((1.0 - coverWidthRatio) * uLandscapeHorizontal + parallaxBoxX, 0.0, max(1.0 - coverWidthRatio, 0.0));
        float rightLimit = leftOffset + coverWidthRatio;

        float mainU = (vTexCoord.x - leftOffset) / max(coverWidthRatio, 0.001);
        float mainV = screenY;

        float mediaAspect = uVideoSize.x / max(uVideoSize.y, 1.0);
        float fitU = mainU;
        float fitV = mainV;
        if (mediaAspect > targetBoxAspect) {
            float scaleX = targetBoxAspect / mediaAspect;
            fitU = (mainU - 0.5) * scaleX + 0.5;
        } else if (mediaAspect < targetBoxAspect) {
            float scaleY = mediaAspect / targetBoxAspect;
            fitV = (mainV - 0.5) * scaleY + 0.5;
        }

        vec2 sharpUv = vec2(clamp(fitU, 0.0, 1.0), clamp(fitV, 0.0, 1.0));
        if ((uMode == 1 || uMode == 2) && uStaticZoom > 1.0001) {
            sharpUv = (sharpUv - vec2(0.5)) / uStaticZoom + vec2(0.5);
        }
        vec2 mirrorUv = vec2(fitU, fitV);
        if (uGyroParallax == 1) {
            float sharpOverscan = 1.0 + 0.028 * uParallaxStrength;
            sharpUv = clamp((sharpUv - vec2(0.5)) / sharpOverscan + vec2(0.5) - uParallaxOffset * vec2(0.011, 0.011) * uParallaxStrength, vec2(0.0), vec2(1.0));
            mirrorUv += uParallaxOffset * vec2(0.036, 0.036) * uParallaxStrength;
        }

        float sideFadeBand = computeEdgeFadeBand(0.22, 0.32, uEdgeSoftness);
        float leftBlurMask = 0.0;
        if (leftOffset > 0.005) {
            leftBlurMask = edgeBlurMaskStart(vTexCoord.x, leftOffset, coverWidthRatio * sideFadeBand);
        }
        float rightBlurMask = 0.0;
        if (rightLimit < 0.995) {
            rightBlurMask = edgeBlurMaskEnd(vTexCoord.x, rightLimit, coverWidthRatio * sideFadeBand);
        }
        float totalBlurFactor = clamp(max(leftBlurMask, rightBlurMask), 0.0, 1.0);

        vec4 sharpColor = sampleSharpMedia(sharpUv);
        vec4 softBlur = texture2D(sSoftBlurTexture, mirrorCoords(sharpUv));
        vec4 silkyBlur;

        vec4 mirroredSilky = sharpColor;
        if (uCoverFluidMix < 0.999) {
            mirroredSilky = sampleSilkyBlur(mirrorUv);

            float distLeft = (leftOffset > 0.005) ? max(leftOffset - vTexCoord.x, 0.0) : 0.0;
            float distRight = (rightLimit < 0.995) ? max(vTexCoord.x - rightLimit, 0.0) : 0.0;
            float distOutside = max(distLeft, distRight);

            if (distOutside > 0.0001) {
                float edgeAnchorU = (distLeft > 0.0) ? 0.025 : 0.975;
                vec3 trueEdgeAvg = sampleTrueVerticalEdgeAvg(edgeAnchorU);
                float trueEdgeLuma = dot(trueEdgeAvg, vec3(0.2126, 0.7152, 0.0722));
                float darkBorderMask = 1.0 - smoothstep(0.04, 0.20, trueEdgeLuma);

                if (uProgressiveFarBlur == 1) {
                    float farStrength = smoothstep(0.10, 1.0, uBlurScale);
                    if (farStrength > 0.001) {
                        float farMix = smoothstep(0.0, 0.13, distOutside) * farStrength;
                        float edgeU = (distLeft > 0.0)
                            ? clamp(0.05 + distLeft * 0.35, 0.05, 0.22)
                            : clamp(0.95 - distRight * 0.35, 0.78, 0.95);
                        float localY = clamp(fitV, 0.05, 0.95);
                        vec4 farLocal = texture2D(sFarBlurTexture, vec2(edgeU, localY));
                        vec4 farAvg = (
                            texture2D(sFarBlurTexture, vec2(edgeU, 0.20)) +
                            texture2D(sFarBlurTexture, vec2(edgeU, 0.50)) +
                            texture2D(sFarBlurTexture, vec2(edgeU, 0.80))
                        ) / 3.0;
                        vec4 farBlur = mix(farLocal, farAvg, farMix * 0.55);
                        if (darkBorderMask > 0.001) {
                            farBlur.rgb = mix(farBlur.rgb, trueEdgeAvg, darkBorderMask * 0.85);
                        }
                        mirroredSilky = mix(mirroredSilky, farBlur, farMix);
                    }
                }

                if (darkBorderMask > 0.001) {
                    float localY = clamp(fitV, 0.05, 0.95);
                    vec3 localEdge = texture2D(sSoftBlurTexture, vec2(edgeAnchorU, localY)).rgb;
                    vec3 darkAnchor = mix(localEdge, trueEdgeAvg, 0.72);
                    float dampMix = smoothstep(0.0, 0.16, distOutside) * darkBorderMask * 0.86;
                    mirroredSilky.rgb = mix(mirroredSilky.rgb, darkAnchor, dampMix);
                }
            }
        }

        vec4 fluidSilky = sharpColor;
        if (uCoverFluidMix > 0.001 && totalBlurFactor > 0.001) {
            vec2 lockCenterScreen = vec2(leftOffset + coverWidthRatio * 0.5, 0.5);
            fluidSilky = vec4(
                sampleFluidRgb(
                    vec2(vTexCoord.x, screenY),
                    screenY,
                    lockCenterScreen,
                    uLockStaticBgStyle,
                    sBlurTexture,
                    uBlurScale,
                    uLockStaticFluidFrosted,
                    totalBlurFactor * uCoverFluidMix,
                    uLockFluidTime,
                    1.0,
                    1
                ),
                1.0
            );
        }

        if (uCoverFluidMix <= 0.001) {
            silkyBlur = mirroredSilky;
        } else if (uCoverFluidMix >= 0.999) {
            silkyBlur = fluidSilky;
        } else {
            silkyBlur = mix(mirroredSilky, fluidSilky, uCoverFluidMix);
        }

        if (abs(uBgToneBalance - 0.5) > 0.001) {
            softBlur.rgb = applyBgToneBalance(softBlur.rgb, uBgToneBalance, 0.50);
            silkyBlur.rgb = applyBgToneBalance(silkyBlur.rgb, uBgToneBalance, 1.0);
        }

        lockColor = blendCoverToBlur(sharpColor, softBlur, silkyBlur, totalBlurFactor);
        lockDither = 1.0;
        float landFrostFactor = (uLockStaticFluidFrosted == 1) ? uCoverFluidMix : 0.0;
        lockGrain = totalBlurFactor * (1.0 - landFrostFactor);

        lockColor.rgb *= (1.0 - uCoverDim);
        lockColor.rgb = applyEdgeGradients(lockColor.rgb, screenY);
    } else {
        // MODO RETRATO: caixa proporcional centralizada verticalmente com blur espelhado e esticamento vertical progressivo
        float baseBoxAspect = (uForceSquare == 1) ? 1.0 : (3.0 / 4.0);
        float minHeightRatio = (uForceSquare == 1) ? 0.38 : 0.45;
        float baseHeightRatio = (uResolution.x / baseBoxAspect) / max(uResolution.y, 1.0);
        baseHeightRatio = clamp(baseHeightRatio, minHeightRatio, 0.68);

        float targetHeightRatio = mix(baseHeightRatio, 0.95, uCoverExpansion);
        float parallaxBoxY = (uGyroParallax == 1) ? (uParallaxOffset.y * 0.005 * uParallaxStrength) : 0.0;
        float topOffset = clamp(mix(uTopOffset, 0.025, uCoverExpansion) + parallaxBoxY, 0.0, max(1.0 - targetHeightRatio, 0.0));

        float currentBoxAspect = uResolution.x / max(uResolution.y * targetHeightRatio, 1.0);

        float scaleX = 1.0;
        float scaleY = 1.0;
        if (!STRETCH_1X1_VERTICALLY) {
            float mediaAspect = uVideoSize.x / max(uVideoSize.y, 1.0);
            if (currentBoxAspect < mediaAspect) {
                scaleX = currentBoxAspect / mediaAspect;
            } else if (uForceSquare == 1 && currentBoxAspect > mediaAspect) {
                scaleY = mediaAspect / currentBoxAspect;
            }
        }

        float bottomLimit = topOffset + targetHeightRatio;
        float centeredX = (vTexCoord.x - 0.5) * scaleX + 0.5;
        float rawMainV = (screenY - topOffset) / targetHeightRatio;
        float mainV = (rawMainV - 0.5) * scaleY + 0.5;
        float mirrorV = (stretchMirroredVertical(rawMainV) - 0.5) * scaleY + 0.5;

        vec2 sharpUv = vec2(centeredX, clamp(mainV, 0.0, 1.0));
        if ((uMode == 1 || uMode == 2) && uStaticZoom > 1.0001) {
            sharpUv = (sharpUv - vec2(0.5)) / uStaticZoom + vec2(0.5);
        }
        vec2 mirrorUv = vec2(centeredX, mirrorV);
        if (uGyroParallax == 1) {
            float sharpOverscan = 1.0 + 0.028 * uParallaxStrength;
            sharpUv = clamp((sharpUv - vec2(0.5)) / sharpOverscan + vec2(0.5) - uParallaxOffset * vec2(0.011, 0.011) * uParallaxStrength, vec2(0.0), vec2(1.0));
            mirrorUv += uParallaxOffset * vec2(0.036, 0.036) * uParallaxStrength;
        }

        float baseTopBand = mix(0.15, 0.045, uCoverExpansion);
        float baseBotBand = mix(0.18, 0.06, uCoverExpansion);
        float fadeBand = computeEdgeFadeBand(baseTopBand, 0.25, uEdgeSoftness);
        float bottomFadeBand = computeEdgeFadeBand(baseBotBand, 0.25, uEdgeSoftness);

        float topBlurMask = 0.0;
        if (topOffset > 0.005) {
            topBlurMask = edgeBlurMaskStart(screenY, topOffset, targetHeightRatio * fadeBand);
        }
        float bottomBlurMask = 0.0;
        if (bottomLimit < 0.995) {
            bottomBlurMask = edgeBlurMaskEnd(screenY, bottomLimit, targetHeightRatio * bottomFadeBand);
        }
        float totalBlurFactor = clamp(max(topBlurMask, bottomBlurMask), 0.0, 1.0);

        vec4 sharpColor = sampleSharpMedia(sharpUv);
        vec4 softBlur = texture2D(sSoftBlurTexture, mirrorCoords(sharpUv));
        vec4 silkyBlur;

        vec4 mirroredSilky = sharpColor;
        if (uCoverFluidMix < 0.999) {
            mirroredSilky = sampleSilkyBlur(mirrorUv);

            float distTop = (topOffset > 0.005) ? max(topOffset - screenY, 0.0) : 0.0;
            float distBot = (bottomLimit < 0.995) ? max(screenY - bottomLimit, 0.0) : 0.0;
            float distOutside = max(distTop, distBot);

            if (distOutside > 0.0001) {
                float edgeAnchorV = (distTop > 0.0) ? 0.025 : 0.975;
                vec3 trueEdgeAvg = sampleTrueHorizontalEdgeAvg(edgeAnchorV);
                float trueEdgeLuma = dot(trueEdgeAvg, vec3(0.2126, 0.7152, 0.0722));
                float darkBorderMask = 1.0 - smoothstep(0.04, 0.20, trueEdgeLuma);

                if (uProgressiveFarBlur == 1) {
                    float farStrength = smoothstep(0.10, 1.0, uBlurScale);
                    if (farStrength > 0.001) {
                        float farMix = smoothstep(0.0, 0.14, distOutside) * farStrength;
                        float edgeV = (distTop > 0.0)
                            ? clamp(0.05 + distTop * 0.35, 0.05, 0.22)
                            : clamp(0.95 - distBot * 0.35, 0.78, 0.95);
                        float localX = clamp(centeredX, 0.05, 0.95);
                        vec4 farLocal = texture2D(sFarBlurTexture, vec2(localX, edgeV));
                        vec4 farAvg = (
                            texture2D(sFarBlurTexture, vec2(0.20, edgeV)) +
                            texture2D(sFarBlurTexture, vec2(0.50, edgeV)) +
                            texture2D(sFarBlurTexture, vec2(0.80, edgeV))
                        ) / 3.0;
                        vec4 farBlur = mix(farLocal, farAvg, farMix * 0.55);
                        if (darkBorderMask > 0.001) {
                            farBlur.rgb = mix(farBlur.rgb, trueEdgeAvg, darkBorderMask * 0.85);
                        }
                        mirroredSilky = mix(mirroredSilky, farBlur, farMix);
                    }
                }

                if (darkBorderMask > 0.001) {
                    float localX = clamp(centeredX, 0.05, 0.95);
                    vec3 localEdge = texture2D(sSoftBlurTexture, vec2(localX, edgeAnchorV)).rgb;
                    vec3 darkAnchor = mix(localEdge, trueEdgeAvg, 0.72);
                    float dampMix = smoothstep(0.0, 0.18, distOutside) * darkBorderMask * 0.86;
                    mirroredSilky.rgb = mix(mirroredSilky.rgb, darkAnchor, dampMix);
                }
            }
        }

        vec4 fluidSilky = sharpColor;
        if (uCoverFluidMix > 0.001 && totalBlurFactor > 0.001) {
            vec2 lockCenterScreen = vec2(0.5, topOffset + targetHeightRatio * 0.5);
            fluidSilky = vec4(
                sampleFluidRgb(
                    vec2(vTexCoord.x, screenY),
                    screenY,
                    lockCenterScreen,
                    uLockStaticBgStyle,
                    sBlurTexture,
                    uBlurScale,
                    uLockStaticFluidFrosted,
                    totalBlurFactor * uCoverFluidMix,
                    uLockFluidTime,
                    1.0,
                    1
                ),
                1.0
            );
        }

        if (uCoverFluidMix <= 0.001) {
            silkyBlur = mirroredSilky;
        } else if (uCoverFluidMix >= 0.999) {
            silkyBlur = fluidSilky;
        } else {
            silkyBlur = mix(mirroredSilky, fluidSilky, uCoverFluidMix);
        }

        if (abs(uBgToneBalance - 0.5) > 0.001) {
            softBlur.rgb = applyBgToneBalance(softBlur.rgb, uBgToneBalance, 0.50);
            silkyBlur.rgb = applyBgToneBalance(silkyBlur.rgb, uBgToneBalance, 1.0);
        }

        lockColor = blendCoverToBlur(sharpColor, softBlur, silkyBlur, totalBlurFactor);
        lockDither = 1.0;
        float portFrostFactor = (uLockStaticFluidFrosted == 1) ? uCoverFluidMix : 0.0;
        lockGrain = totalBlurFactor * (1.0 - portFrostFactor);

        lockColor.rgb *= (1.0 - uCoverDim);
        lockColor.rgb = applyEdgeGradients(lockColor.rgb, screenY);
    }

    if (uHomeAlpha > 0.001) {
        vec4 homeColor = computeHomeLayerColor(screenY);
        float homeDitherMask = (uHomeUseBlur == 1) ? 1.0 : 0.0;
        float homeGrainMask = (uHomeUseBlur == 1 && uHomeFluidFrosted == 0) ? 1.0 : 0.0;
        finalColor = mix(lockColor, homeColor, uHomeAlpha);
        ditherMask = mix(lockDither, homeDitherMask, uHomeAlpha);
        grainMask = mix(lockGrain, homeGrainMask, uHomeAlpha);
    } else {
        finalColor = lockColor;
        ditherMask = lockDither;
        grainMask = lockGrain;
    }
}

if (ditherMask > 0.001) {
    float ign = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
    finalColor.rgb += vec3(ign * (1.25 / 255.0) * ditherMask);
    if (uFilmGrainEnabled == 1 && grainMask > 0.001) {
        finalColor.rgb += vec3(ign * 0.028 * grainMask);
    }
    finalColor.rgb = clamp(finalColor.rgb, 0.0, 1.0);
}

if (uShowMetadata == 1 && (uMode == 1 || uMode == 2) && uMetadataAlpha > 0.001) {
    float metaTop = uMetadataUvBounds.x + uMetadataOffsetY;
    float metaBot = uMetadataUvBounds.y + uMetadataOffsetY;
    if (screenY >= metaTop && screenY <= metaBot) {
        float metaV = clamp((screenY - metaTop) / max(metaBot - metaTop, 0.0001), 0.0, 1.0);
        vec2 metaUv = vec2(vTexCoord.x, metaV);
        vec4 metaColor = texture2D(sMetadataTexture, metaUv);
        metaColor = applyAnimatedTextColor(
            metaColor,
            metaUv,
            uMetaColorAnimMode,
            uMetaColorTime,
            uMetaColor0,
            uMetaColor1,
            uMetaColor2,
            0.46,
            0.66
        );
        float mAlpha = clamp(metaColor.a * uMetadataAlpha, 0.0, 1.0);
        finalColor.rgb = clamp(metaColor.rgb * uMetadataAlpha + finalColor.rgb * (1.0 - mAlpha), 0.0, 1.0);
    }
}

if (uShowLyrics == 1 && (uMode == 1 || uMode == 2) && uLyricsAlpha > 0.001) {
    float lyrTop = uLyricsUvBounds.x;
    float lyrBot = uLyricsUvBounds.y;
    if (screenY >= lyrTop && screenY <= lyrBot) {
        float lyrV = clamp((screenY - lyrTop) / max(lyrBot - lyrTop, 0.0001), 0.0, 1.0);
        vec2 lyrUv = vec2(vTexCoord.x, lyrV);
        vec4 lyrColor = texture2D(sLyricsTexture, lyrUv);
        lyrColor = applyAnimatedTextColor(
            lyrColor,
            lyrUv,
            uLyricsColorAnimMode,
            uLyricsColorTime,
            uLyricsColor0,
            uLyricsColor1,
            uLyricsColor2,
            0.50,
            0.70
        );
        float lAlpha = clamp(lyrColor.a * uLyricsAlpha, 0.0, 1.0);
        finalColor.rgb = clamp(lyrColor.rgb * uLyricsAlpha + finalColor.rgb * (1.0 - lAlpha), 0.0, 1.0);
    }
}

if (uTrackFadeAlpha < 0.999) {
    vec4 prevColor = texture2D(sPrevFrameTexture, vTexCoord);
    gl_FragColor = applyTrackTransition(prevColor, finalColor, vTexCoord, uTrackFadeAlpha);
} else {
    gl_FragColor = finalColor;
}
}

""".trimIndent()

    val COMPOSITE_FRAGMENT_SHADER: String
        get() = COMPOSITE_FRAGMENT_SHADER_PART_1 + "\n" + COMPOSITE_FRAGMENT_SHADER_PART_2
}
