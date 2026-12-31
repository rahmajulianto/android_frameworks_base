package com.android.systemui.qs.ios;

import android.graphics.Bitmap;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Hardware-accelerated OpenGL ES 3.0 backport of Luma 0.44.0's Glasmio
 * (Apache-2.0) liquid glass optical refraction shader + separable GPU blur.
 *
 * Replaces Android 13+ RuntimeShader and Android 12+ RenderEffect.createBlurEffect
 * on Android 10 (API 29) using standard EGL14 + GLES30 offscreen FBOs.
 * Must be called exclusively from the dedicated IosGlassBlurWorker thread.
 */
final class GlasmioGpuRenderer {
    private static final String TAG = "GlasmioGpuRenderer";
    private static final int MAX_CARD_EDGE = 480;
    private static final float CARD_RENDER_SCALE = 0.58f;

    private static final String VS_QUAD =
            "#version 300 es\n"
            + "layout(location = 0) in vec2 aPos;\n"
            + "layout(location = 1) in vec2 aUv;\n"
            + "out vec2 vUv;\n"
            + "void main() {\n"
            + "    vUv = aUv;\n"
            + "    gl_Position = vec4(aPos, 0.0, 1.0);\n"
            + "}\n";

    private static final String FS_BLUR =
            "#version 300 es\n"
            + "precision mediump float;\n"
            + "uniform sampler2D uTex;\n"
            + "uniform vec2 uStep;\n"
            + "in vec2 vUv;\n"
            + "out vec4 fragColor;\n"
            + "void main() {\n"
            + "    vec4 sum = texture(uTex, vUv) * 0.227027;\n"
            + "    sum += texture(uTex, clamp(vUv + uStep * 1.384615, vec2(0.002), vec2(0.998))) * 0.316216;\n"
            + "    sum += texture(uTex, clamp(vUv - uStep * 1.384615, vec2(0.002), vec2(0.998))) * 0.316216;\n"
            + "    sum += texture(uTex, clamp(vUv + uStep * 3.230769, vec2(0.002), vec2(0.998))) * 0.070270;\n"
            + "    sum += texture(uTex, clamp(vUv - uStep * 3.230769, vec2(0.002), vec2(0.998))) * 0.070270;\n"
            + "    fragColor = sum;\n"
            + "}\n";

    // Verbatim GLSL ES 3.0 port of Luma o/q7.java (Glasmio NativeGlassRefraction.kt, Apache-2.0)
    private static final String FS_GLASMIO =
            "#version 300 es\n"
            + "precision highp float;\n"
            + "uniform sampler2D uBackdrop;\n"
            + "uniform vec2 uScreenSize;\n"
            + "uniform vec2 uCardOrigin;\n"
            + "uniform vec2 uCardSize;\n"
            + "uniform float uRadius;\n"
            + "uniform float uDensity;\n"
            + "uniform float uOpacity;\n"
            + "uniform float uFrost;\n"
            + "uniform float uBend;\n"
            + "uniform float uDark;\n"
            + "uniform float uRimWidth;\n"
            + "uniform float uHighlights;\n"
            + "uniform float uDispersion;\n"
            + "uniform float uSaturation;\n"
            + "uniform float uInnerSheen;\n"
            + "uniform float uMaxLuma;\n"
            + "in vec2 vUv;\n"
            + "out vec4 fragColor;\n"
            + "\n"
            + "vec4 evalBackdrop(vec2 localXy) {\n"
            + "    vec2 screenXy = clamp(uCardOrigin + localXy, vec2(0.5), uScreenSize - vec2(0.5));\n"
            + "    return texture(uBackdrop, screenXy / uScreenSize);\n"
            + "}\n"
            + "\n"
            + "void main() {\n"
            + "    vec2 xy = vUv * uCardSize;\n"
            + "    vec2 p = xy - uCardSize * 0.5;\n"
            + "    float r = min(uRadius, min(uCardSize.x, uCardSize.y) * 0.5);\n"
            + "    vec2 q = abs(p) - (uCardSize * 0.5 - r);\n"
            + "    vec2 outside = max(q, vec2(0.0));\n"
            + "    float dist = length(outside) + min(max(q.x, q.y), 0.0) - r;\n"
            + "    float coverage = 1.0 - smoothstep(-0.8, 0.8, dist);\n"
            + "    if (coverage <= 0.0) {\n"
            + "        fragColor = vec4(0.0);\n"
            + "        return;\n"
            + "    }\n"
            + "    vec2 normal;\n"
            + "    if (length(outside) > 0.001) {\n"
            + "        normal = normalize(outside) * sign(p);\n"
            + "    } else {\n"
            + "        normal = (q.x > q.y) ? vec2(sign(p.x), 0.0) : vec2(0.0, sign(p.y));\n"
            + "    }\n"
            + "    // Scalar displacement adapted from Glasmio NativeGlassRefraction.kt (Apache-2.0).\n"
            + "    float u = clamp(-dist / max(uRimWidth * uDensity, 1.0), 0.0, 1.0);\n"
            + "    float lens = (1.0 - clamp(sqrt(max(u * (2.0 - u), 0.0)), 0.0, 1.0)) * uBend * uDensity;\n"
            + "    vec2 samplePoint = clamp(xy - normal * lens, vec2(0.5), uCardSize - vec2(0.5));\n"
            + "    vec4 src = evalBackdrop(samplePoint);\n"
            + "    vec3 color = (src.a > 0.01) ? (src.rgb / src.a) : vec3(0.0);\n"
            + "    if (uDispersion > 0.001 && lens > 0.01) {\n"
            + "        vec2 spread = normal * lens * uDispersion * 0.18;\n"
            + "        vec4 redS = evalBackdrop(clamp(samplePoint + spread, vec2(0.5), uCardSize - vec2(0.5)));\n"
            + "        vec4 blueS = evalBackdrop(clamp(samplePoint - spread, vec2(0.5), uCardSize - vec2(0.5)));\n"
            + "        color.r = redS.r / max(redS.a, 0.001);\n"
            + "        color.b = blueS.b / max(blueS.a, 0.001);\n"
            + "    }\n"
            + "    float luminance = dot(color, vec3(0.2126, 0.7152, 0.0722));\n"
            + "    // Glasmio pre-face luminance transfer; preserve chroma in bright scenes.\n"
            + "    float gain = clamp(1.0 - luminance * (1.0 - uMaxLuma), 0.0, 1.0);\n"
            + "    color = mix(vec3(gain * luminance), gain * color, 1.0 + 0.3 * (1.0 - gain));\n"
            + "    luminance = dot(color, vec3(0.2126, 0.7152, 0.0722));\n"
            + "    color = mix(vec3(luminance), color, uSaturation);\n"
            + "    vec3 tint = mix(vec3(0.95, 0.97, 1.00), vec3(0.30, 0.32, 0.38), uDark);\n"
            + "    float a = src.a + uFrost * (1.0 - src.a);\n"
            + "    color = mix(color, tint, (src.a > 0.01) ? uFrost : 1.0);\n"
            + "    float light = dot(normal, normalize(vec2(-0.62, -0.78)));\n"
            + "    float opposing = max(light, 0.0) * 0.72 + max(-light, 0.0) * 0.44;\n"
            + "    float hairline = 1.0 - smoothstep(0.40 * uDensity, 1.20 * uDensity, abs(dist + 0.52 * uDensity));\n"
            + "    float inner = exp(-abs(dist + 2.4 * uDensity) / max(1.6 * uDensity, 0.5)) * 0.11;\n"
            + "    float sheen = pow(clamp(1.0 - xy.y / max(uCardSize.y * 0.48, 1.0), 0.0, 1.0), 2.2) * 0.075;\n"
            + "    float shine = hairline * (0.18 + opposing) * uHighlights + (inner * (0.35 + max(light, 0.0) * 0.65) + sheen) * uInnerSheen;\n"
            + "    float outAlpha = clamp(a + shine * (1.0 - a), 0.0, 1.0);\n"
            + "    vec3 premul = color * a + vec3(shine) * (1.0 - a * 0.45);\n"
            + "    fragColor = vec4(clamp(premul, 0.0, outAlpha) * (coverage * uOpacity), outAlpha * coverage * uOpacity);\n"
            + "}\n";

    private boolean mInitAttempted = false;
    private boolean mReady = false;

    private EGLDisplay mDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext mContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface mPbuffer = EGL14.EGL_NO_SURFACE;

    private int mBlurProgram = 0;
    private int mBlurTexLoc = -1;
    private int mBlurStepLoc = -1;

    private int mGlasmioProgram = 0;
    private int mGLocBackdrop = -1;
    private int mGLocScreenSize = -1;
    private int mGLocCardOrigin = -1;
    private int mGLocCardSize = -1;
    private int mGLocRadius = -1;
    private int mGLocDensity = -1;
    private int mGLocOpacity = -1;
    private int mGLocFrost = -1;
    private int mGLocBend = -1;
    private int mGLocDark = -1;
    private int mGLocRimWidth = -1;
    private int mGLocHighlights = -1;
    private int mGLocDispersion = -1;
    private int mGLocSaturation = -1;
    private int mGLocInnerSheen = -1;
    private int mGLocMaxLuma = -1;

    private int mFbo = 0;
    private int mScratchTex = 0;
    private int mScratchW = 0, mScratchH = 0;

    private int mLiveBlurTex = 0;
    private int mLiveTexW = 0, mLiveTexH = 0;

    private int mWallBlurTex = 0;
    private int mWallTexW = 0, mWallTexH = 0;

    private int mCardTex = 0;
    private int mCardTexW = 0, mCardTexH = 0;

    private FloatBuffer mQuadBuf;
    private ByteBuffer mReadBuf;

    boolean ensureInit() {
        if (mInitAttempted) return mReady;
        mInitAttempted = true;
        try {
            mDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (mDisplay == EGL14.EGL_NO_DISPLAY) return false;
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(mDisplay, ver, 0, ver, 1)) return false;

            int[] cfgAttribs = {
                EGL14.EGL_RENDERABLE_TYPE, 0x0040,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] numCfg = new int[1];
            if (!EGL14.eglChooseConfig(mDisplay, cfgAttribs, 0, configs, 0, 1, numCfg, 0) || numCfg[0] == 0) {
                cfgAttribs[1] = EGL14.EGL_OPENGL_ES2_BIT;
                if (!EGL14.eglChooseConfig(mDisplay, cfgAttribs, 0, configs, 0, 1, numCfg, 0) || numCfg[0] == 0) {
                    return false;
                }
            }

            int[] ctxAttribs = { EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE };
            mContext = EGL14.eglCreateContext(mDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (mContext == EGL14.EGL_NO_CONTEXT) return false;

            int[] pbAttribs = { EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE };
            mPbuffer = EGL14.eglCreatePbufferSurface(mDisplay, configs[0], pbAttribs, 0);
            if (mPbuffer == EGL14.EGL_NO_SURFACE) return false;

            if (!EGL14.eglMakeCurrent(mDisplay, mPbuffer, mPbuffer, mContext)) return false;

            mBlurProgram = linkProgram(VS_QUAD, FS_BLUR);
            mGlasmioProgram = linkProgram(VS_QUAD, FS_GLASMIO);
            if (mBlurProgram == 0 || mGlasmioProgram == 0) return false;

            mBlurTexLoc = GLES30.glGetUniformLocation(mBlurProgram, "uTex");
            mBlurStepLoc = GLES30.glGetUniformLocation(mBlurProgram, "uStep");

            mGLocBackdrop = GLES30.glGetUniformLocation(mGlasmioProgram, "uBackdrop");
            mGLocScreenSize = GLES30.glGetUniformLocation(mGlasmioProgram, "uScreenSize");
            mGLocCardOrigin = GLES30.glGetUniformLocation(mGlasmioProgram, "uCardOrigin");
            mGLocCardSize = GLES30.glGetUniformLocation(mGlasmioProgram, "uCardSize");
            mGLocRadius = GLES30.glGetUniformLocation(mGlasmioProgram, "uRadius");
            mGLocDensity = GLES30.glGetUniformLocation(mGlasmioProgram, "uDensity");
            mGLocOpacity = GLES30.glGetUniformLocation(mGlasmioProgram, "uOpacity");
            mGLocFrost = GLES30.glGetUniformLocation(mGlasmioProgram, "uFrost");
            mGLocBend = GLES30.glGetUniformLocation(mGlasmioProgram, "uBend");
            mGLocDark = GLES30.glGetUniformLocation(mGlasmioProgram, "uDark");
            mGLocRimWidth = GLES30.glGetUniformLocation(mGlasmioProgram, "uRimWidth");
            mGLocHighlights = GLES30.glGetUniformLocation(mGlasmioProgram, "uHighlights");
            mGLocDispersion = GLES30.glGetUniformLocation(mGlasmioProgram, "uDispersion");
            mGLocSaturation = GLES30.glGetUniformLocation(mGlasmioProgram, "uSaturation");
            mGLocInnerSheen = GLES30.glGetUniformLocation(mGlasmioProgram, "uInnerSheen");
            mGLocMaxLuma = GLES30.glGetUniformLocation(mGlasmioProgram, "uMaxLuma");

            int[] fbos = new int[1];
            GLES30.glGenFramebuffers(1, fbos, 0);
            mFbo = fbos[0];

            float[] quad = {
                -1f, -1f,  0f, 0f,
                 1f, -1f,  1f, 0f,
                -1f,  1f,  0f, 1f,
                 1f,  1f,  1f, 1f,
            };
            mQuadBuf = ByteBuffer.allocateDirect(quad.length * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            mQuadBuf.put(quad).position(0);

            GLES30.glDisable(GLES30.GL_DEPTH_TEST);
            GLES30.glDisable(GLES30.GL_BLEND);
            mReady = true;
            Log.i(TAG, "Glasmio GLES30 optical shader initialized on " + GLES30.glGetString(GLES30.GL_RENDERER));
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Glasmio GLES30 init failed, falling back to RenderScript: " + t.getMessage());
            mReady = false;
            return false;
        }
    }

    private static int compileShader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e(TAG, "Shader compile error: " + GLES30.glGetShaderInfoLog(s));
            GLES30.glDeleteShader(s);
            return 0;
        }
        return s;
    }

    private static int linkProgram(String vsSrc, String fsSrc) {
        int vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc);
        int fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc);
        if (vs == 0 || fs == 0) return 0;
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, vs);
        GLES30.glAttachShader(p, fs);
        GLES30.glLinkProgram(p);
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e(TAG, "Program link error: " + GLES30.glGetProgramInfoLog(p));
            GLES30.glDeleteProgram(p);
            return 0;
        }
        return p;
    }

    private static int createTex() {
        int[] t = new int[1];
        GLES30.glGenTextures(1, t, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0]);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        return t[0];
    }

    private static void allocTex(int tex, int w, int h) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
    }

    private void drawQuad() {
        mQuadBuf.position(0);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, mQuadBuf);
        mQuadBuf.position(2);
        GLES30.glEnableVertexAttribArray(1);
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, mQuadBuf);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }

    private ByteBuffer ensureReadBuf(int bytes) {
        if (mReadBuf == null || mReadBuf.capacity() < bytes) {
            mReadBuf = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        }
        mReadBuf.clear();
        mReadBuf.limit(bytes);
        return mReadBuf;
    }

    Bitmap uploadAndBlurBackdrop(Bitmap raw, float blurDp, float density, float captureScale, boolean live) {
        if (raw == null || raw.isRecycled() || !ensureInit()) return null;
        if (!EGL14.eglMakeCurrent(mDisplay, mPbuffer, mPbuffer, mContext)) return null;

        int w = raw.getWidth();
        int h = raw.getHeight();
        if (w <= 0 || h <= 0) return null;

        int dstTex;
        if (live) {
            if (mLiveBlurTex == 0) mLiveBlurTex = createTex();
            dstTex = mLiveBlurTex;
            mLiveTexW = w;
            mLiveTexH = h;
        } else {
            if (mWallBlurTex == 0) mWallBlurTex = createTex();
            dstTex = mWallBlurTex;
            mWallTexW = w;
            mWallTexH = h;
        }

        if (mScratchTex == 0) mScratchTex = createTex();
        if (mScratchW != w || mScratchH != h) {
            allocTex(mScratchTex, w, h);
            mScratchW = w;
            mScratchH = h;
        }

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dstTex);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, raw, 0);

        float texelRadius = blurDp * density * captureScale;
        if (texelRadius > 0.2f) {
            int passes = texelRadius > 14f ? 3 : (texelRadius > 6.5f ? 2 : 1);
            float perPass = texelRadius / (passes * 2.6f);

            GLES30.glViewport(0, 0, w, h);
            GLES30.glUseProgram(mBlurProgram);
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
            GLES30.glUniform1i(mBlurTexLoc, 0);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mFbo);

            for (int i = 0; i < passes; i++) {
                float step = Math.max(0.55f, perPass * (1.0f + i * 0.28f));

                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                        GLES30.GL_TEXTURE_2D, mScratchTex, 0);
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dstTex);
                GLES30.glUniform2f(mBlurStepLoc, step / (float) w, 0f);
                drawQuad();

                GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                        GLES30.GL_TEXTURE_2D, dstTex, 0);
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mScratchTex);
                GLES30.glUniform2f(mBlurStepLoc, 0f, step / (float) h);
                drawQuad();
            }
        } else {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mFbo);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                    GLES30.GL_TEXTURE_2D, dstTex, 0);
        }

        ByteBuffer buf = ensureReadBuf(w * h * 4);
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        buf.rewind();
        out.copyPixelsFromBuffer(buf);
        return out;
    }

    boolean hasBackdropTex(boolean live) {
        return mReady && (live ? (mLiveBlurTex != 0 && mLiveTexW > 0) : (mWallBlurTex != 0 && mWallTexW > 0));
    }

    Bitmap renderGlassCard(boolean live, int screenW, int screenH,
            int cardLeft, int cardTop, int cardW, int cardH,
            float radiusPx, float density, boolean dark,
            LumaGlassConfig cfg, float frostOverride, float bendOverride,
            Bitmap reuse) {
        if (!ensureInit() || !hasBackdropTex(live) || cardW <= 1 || cardH <= 1 || screenW <= 1 || screenH <= 1) {
            return null;
        }
        if (!EGL14.eglMakeCurrent(mDisplay, mPbuffer, mPbuffer, mContext)) return null;

        float scale = CARD_RENDER_SCALE;
        int maxEdge = Math.max(cardW, cardH);
        if (maxEdge * scale > MAX_CARD_EDGE) {
            scale = (float) MAX_CARD_EDGE / (float) maxEdge;
        }
        int rw = Math.max(32, Math.round(cardW * scale));
        int rh = Math.max(32, Math.round(cardH * scale));

        if (mCardTex == 0) mCardTex = createTex();
        if (mCardTexW != rw || mCardTexH != rh) {
            allocTex(mCardTex, rw, rh);
            mCardTexW = rw;
            mCardTexH = rh;
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mFbo);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, mCardTex, 0);
        GLES30.glViewport(0, 0, rw, rh);
        GLES30.glClearColor(0f, 0f, 0f, 0f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);

        GLES30.glUseProgram(mGlasmioProgram);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, live ? mLiveBlurTex : mWallBlurTex);
        GLES30.glUniform1i(mGLocBackdrop, 0);

        float frost = frostOverride >= 0f ? frostOverride : cfg.getTint();
        float bend = bendOverride >= 0f ? bendOverride : cfg.getRefractionDp();

        GLES30.glUniform2f(mGLocScreenSize, (float) screenW, (float) screenH);
        GLES30.glUniform2f(mGLocCardOrigin, (float) cardLeft, (float) cardTop);
        GLES30.glUniform2f(mGLocCardSize, (float) cardW, (float) cardH);
        GLES30.glUniform1f(mGLocRadius, radiusPx);
        GLES30.glUniform1f(mGLocDensity, density);
        GLES30.glUniform1f(mGLocOpacity, cfg.getOpacity());
        GLES30.glUniform1f(mGLocFrost, frost);
        GLES30.glUniform1f(mGLocBend, bend);
        GLES30.glUniform1f(mGLocDark, dark ? 1.0f : 0.0f);
        GLES30.glUniform1f(mGLocRimWidth, cfg.getRimWidthDp());
        GLES30.glUniform1f(mGLocHighlights, cfg.getHighlights());
        GLES30.glUniform1f(mGLocDispersion, cfg.getDispersion());
        GLES30.glUniform1f(mGLocSaturation, cfg.getSaturation());
        GLES30.glUniform1f(mGLocInnerSheen, cfg.getInnerSheen());
        GLES30.glUniform1f(mGLocMaxLuma, cfg.getLuminance());

        drawQuad();

        ByteBuffer buf = ensureReadBuf(rw * rh * 4);
        GLES30.glReadPixels(0, 0, rw, rh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);

        Bitmap out;
        if (reuse != null && !reuse.isRecycled() && reuse.isMutable()
                && reuse.getWidth() == rw && reuse.getHeight() == rh) {
            out = reuse;
        } else {
            out = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
        }
        buf.rewind();
        out.copyPixelsFromBuffer(buf);
        return out;
    }
}
