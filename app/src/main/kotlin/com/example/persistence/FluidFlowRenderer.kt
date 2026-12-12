package com.example.persistence

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.exp

/**
 * 流体进度 GLES3 渲染器，片元着色器与 nebula-capsules 的 ProgressFlowRenderer 基本一致。
 * 上游用 CSS border-radius 裁剪胶囊；Android 端在片元里按 16dp 圆角方框裁剪，
 * 圆角外填回卡片底色。
 */
internal class FluidFlowRenderer(private val preset: FluidPreset) : GLSurfaceView.Renderer {

    @Volatile private var targetProgress = 0f
    private var displayedProgress = 0f
    private var startTimeNanos = 0L
    private var lastFrameNanos = 0L
    private var surfaceWidth = 1
    private var surfaceHeight = 1

    private var program = 0
    private var positionAttrib = 0
    private var buffer = 0
    private var motionTexture = 0
    private var effectTexture = 0

    private val uniformLocations = IntArray(17)

    @Volatile var cardColor: FloatArray = floatArrayOf(0.969f, 0.969f, 0.969f)

    /** 圆角方框的圆角半径（单位：像素），由 FluidProgressView 按 16dp 传入。 */
    @Volatile var cornerRadiusPx: Float = 0f

    fun setProgress(value: Int) {
        targetProgress = value.coerceIn(0, 100).toFloat()
    }

    fun setCornerRadius(radiusPx: Float) {
        cornerRadiusPx = radiusPx
    }

    fun setCardColor(color: Int) {
        cardColor = floatArrayOf(
            ((color shr 16) and 0xFF) / 255f,
            ((color shr 8) and 0xFF) / 255f,
            (color and 0xFF) / 255f,
        )
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        program = createProgram()
        positionAttrib = GLES30.glGetAttribLocation(program, "a_position")
        val names = arrayOf(
            "u_resolution", "u_time", "u_progress", "u_seed", "u_profile", "u_motion",
            "u_effect", "u_hasEffect", "u_effectFrames", "u_motionDuration", "u_motionScale",
            "u_dark", "u_accentA", "u_accentB", "u_glow", "u_cardColor", "u_cornerRadius",
        )
        for (i in names.indices) uniformLocations[i] = GLES30.glGetUniformLocation(program, names[i])

        val buffers = IntArray(1)
        GLES30.glGenBuffers(1, buffers, 0)
        buffer = buffers[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        val vertices = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, 1f)
        val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().put(vertices)
        vertexBuffer.position(0)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vertexBuffer, GLES30.GL_STATIC_DRAW,
        )

        motionTexture = uploadMotionTexture()
        effectTexture = uploadDummyEffectTexture()
        startTimeNanos = System.nanoTime()
        lastFrameNanos = startTimeNanos
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val time = (now - startTimeNanos) / 1_000_000_000f
        val dt = ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = now
        displayedProgress += (targetProgress - displayedProgress) * (1f - exp(-dt * 6f))

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(program)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glEnableVertexAttribArray(positionAttrib)
        GLES30.glVertexAttribPointer(positionAttrib, 2, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glUniform2f(uniformLocations[0], surfaceWidth.toFloat(), surfaceHeight.toFloat())
        GLES30.glUniform1f(uniformLocations[1], time)
        GLES30.glUniform1f(uniformLocations[2], displayedProgress / 100f)
        GLES30.glUniform1f(uniformLocations[3], preset.seed)
        GLES30.glUniform1f(uniformLocations[4], preset.profileIndex.toFloat())

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, motionTexture)
        GLES30.glUniform1i(uniformLocations[5], 0)
        GLES30.glUniform1f(uniformLocations[9], PROGRESS_MOTION_DURATION)
        GLES30.glUniform1f(uniformLocations[10], preset.motionScale)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, effectTexture)
        GLES30.glUniform1i(uniformLocations[6], 1)
        GLES30.glUniform1f(uniformLocations[7], 0f) // u_hasEffect：无参考图集，纯程序化
        GLES30.glUniform1f(uniformLocations[8], 24f)

        val colors = preset.colors01
        GLES30.glUniform3fv(uniformLocations[11], 1, colors[0], 0)
        GLES30.glUniform3fv(uniformLocations[12], 1, colors[1], 0)
        GLES30.glUniform3fv(uniformLocations[13], 1, colors[2], 0)
        GLES30.glUniform3fv(uniformLocations[14], 1, colors[3], 0)
        GLES30.glUniform3fv(uniformLocations[15], 1, cardColor, 0)
        GLES30.glUniform1f(uniformLocations[16], cornerRadiusPx)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
    }

    private fun uploadMotionTexture(): Int {
        val data = motionData(preset)
        val buffer = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder()).put(data)
        buffer.position(0)
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val texture = textures[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8,
            MOTION_TEXTURE_WIDTH, MOTION_TEXTURE_HEIGHT, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, buffer,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return texture
    }

    private fun uploadDummyEffectTexture(): Int {
        val buffer = ByteBuffer.allocateDirect(3).put(byteArrayOf(32, 33, 38))
        buffer.position(0)
        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        val texture = textures[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGB, 1, 1, 0,
            GLES30.GL_RGB, GLES30.GL_UNSIGNED_BYTE, buffer,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        return texture
    }

    private fun createProgram(): Int {
        val vertex = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertex)
        GLES30.glAttachShader(program, fragment)
        GLES30.glLinkProgram(program)
        GLES30.glDeleteShader(vertex)
        GLES30.glDeleteShader(fragment)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] == GLES30.GL_TRUE) {
            "流体进度着色器链接失败：${GLES30.glGetProgramInfoLog(program)}"
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] == GLES30.GL_TRUE) {
            "流体进度着色器编译失败：${GLES30.glGetShaderInfoLog(shader)}"
        }
        return shader
    }

    private companion object {
        private const val VERTEX_SHADER = """
#version 300 es
in vec2 a_position;
out vec2 v_uv;
void main() {
  v_uv = a_position * 0.5 + 0.5;
  gl_Position = vec4(a_position, 0.0, 1.0);
}
"""
        private const val FRAGMENT_SHADER = """
#version 300 es
precision highp float;

in vec2 v_uv;
out vec4 outColor;

uniform vec2 u_resolution;
uniform float u_time;
uniform float u_progress;
uniform float u_seed;
uniform float u_profile;
uniform sampler2D u_motion;
uniform sampler2D u_effect;
uniform float u_hasEffect;
uniform float u_effectFrames;
uniform float u_motionDuration;
uniform float u_motionScale;
uniform vec3 u_dark;
uniform vec3 u_accentA;
uniform vec3 u_accentB;
uniform vec3 u_glow;
uniform vec3 u_cardColor;
uniform float u_cornerRadius;

float hash21(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32 + u_seed * 11.7);
  return fract(p.x * p.y);
}

float noise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  float a = hash21(i);
  float b = hash21(i + vec2(1.0, 0.0));
  float c = hash21(i + vec2(0.0, 1.0));
  float d = hash21(i + vec2(1.0, 1.0));
  return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
  float value = 0.0;
  float amplitude = 0.55;
  mat2 rotation = mat2(0.82, 0.57, -0.57, 0.82);
  for (int i = 0; i < 6; i++) {
    value += noise(p) * amplitude;
    p = rotation * p * 2.02 + 13.7;
    amplitude *= 0.48;
  }
  return value;
}

float gaussian(float value, float center, float width) {
  float delta = (value - center) / max(width, 0.0001);
  return exp(-delta * delta);
}

float profileMix(float model, float agent, float visual) {
  if (u_profile < 0.5) return model;
  if (u_profile < 1.5) return agent;
  return visual;
}

float motionSample(float y, float t) {
  float phase = fract(t / max(u_motionDuration, 0.001));
  float captured = texture(u_motion, vec2(phase, 1.0 - clamp(y, 0.0, 1.0))).r;
  return (captured * 2.0 - 1.0) * u_motionScale;
}

float edgeDisplacement(float y, float t) {
  return motionSample(y, t);
}

float flowDisplacement(float y, float t) {
  return (
    motionSample(y - 0.024, t) * 0.08 +
    motionSample(y - 0.012, t) * 0.18 +
    motionSample(y, t) * 0.48 +
    motionSample(y + 0.012, t) * 0.18 +
    motionSample(y + 0.024, t) * 0.08
  );
}

float ellipseRing(vec2 p, float radius, float width) {
  return gaussian(length(p), radius, width);
}

void main() {
  vec2 uv = v_uv;
  float t = u_time;
  float edge = u_progress + edgeDisplacement(uv.y, t);
  float flowEdge = u_progress + flowDisplacement(uv.y, t);
  float d = uv.x - edge;
  float fd = uv.x - flowEdge;

  vec3 rightBase = vec3(0.125, 0.129, 0.145);
  vec3 color = rightBase;

  float leftMask = 1.0 - smoothstep(-0.001, 0.002, d);
  color = mix(color, u_dark, leftMask * profileMix(0.96, 0.92, 0.96));

  vec2 flowP = vec2((fd + 0.10) * 6.2, uv.y * 1.95);
  float flowA = fbm(flowP + vec2(-t * 0.22, t * 0.27) + u_seed * 1.7);
  float flowB = fbm(flowP * 1.52 + vec2(t * 0.28, -t * 0.36) + 8.2 + u_seed);
  float flowC = fbm(flowP * 2.25 + vec2(-t * 0.41, t * 0.46) + 19.0);

  float farCenter = profileMix(-0.060, -0.079, -0.045) + (flowA - 0.5) * profileMix(0.018, 0.022, 0.014);
  float midCenter = profileMix(-0.039, -0.052, -0.030) + (flowB - 0.5) * profileMix(0.013, 0.016, 0.010);
  float hotCenter = profileMix(-0.026, -0.029, -0.023) + (flowC - 0.5) * 0.010;

  float farBand = gaussian(fd, farCenter, profileMix(0.035, 0.049, 0.030));
  float midBand = gaussian(fd, midCenter, profileMix(0.026, 0.034, 0.026));
  float hotBand = gaussian(fd, hotCenter, profileMix(0.023, 0.027, 0.026));
  float darkTrough = gaussian(fd, profileMix(-0.050, -0.058, -0.044) + (flowB - 0.5) * 0.010, profileMix(0.020, 0.025, 0.021));

  float ringY = 0.47 + sin(t * 0.58 + u_seed * 2.4) * 0.12;
  vec2 ringP = vec2((fd + 0.086) / 0.078, (uv.y - ringY) / 0.25);
  ringP += vec2((flowB - 0.5) * 0.08, (flowA - 0.5) * 0.06);
  float ringTexture = fbm(ringP * 2.15 + vec2(t * 0.18, -t * 0.14) + u_seed * 1.9);
  float ring = ellipseRing(ringP, 0.66, 0.32) * (0.30 + 0.64 * ringTexture);
  float ringCore = gaussian(length(ringP), 0.25, 0.25);
  float ringPulse = smoothstep(0.58, 0.90, 0.5 + 0.5 * sin(t * 0.82 + u_seed * 4.1));
  float modelRing = ring * ringPulse * (1.0 - step(0.5, u_profile));
  float visualRing = ring * 0.16 * step(1.5, u_profile) * ringPulse;

  float cloudGate = leftMask * smoothstep(-0.30, -0.008, fd);
  float textureA = smoothstep(0.24, 0.92, flowA * 0.72 + flowB * 0.42);
  float textureB = smoothstep(0.28, 0.94, flowB * 0.68 + flowC * 0.38);

  vec3 hotColor = u_accentB;
  color += u_accentA * farBand * cloudGate * (0.07 + textureA * profileMix(0.42, 0.24, 0.40));
  color += u_accentB * midBand * cloudGate * (0.15 + textureB * profileMix(0.70, 0.46, 0.68));
  color += hotColor * hotBand * cloudGate * profileMix(0.88, 0.62, 0.84);
  float modelMask = 1.0 - step(0.5, u_profile);
  color += u_accentA * (modelRing + visualRing) * cloudGate * profileMix(0.54, 0.0, 0.34);
  color *= 1.0 - darkTrough * profileMix(0.44, 0.24, 0.24) * cloudGate;
  color *= 1.0 - ringCore * modelMask * ringPulse * 0.44 * cloudGate;

  float broadHalo = exp(-abs(d) * 96.0);
  float innerHalo = exp(-abs(d) * 176.0);
  float colorCore = exp(-abs(d) * 360.0);
  float sharpCore = exp(-abs(d) * 760.0);
  float leftGate = 1.0 - smoothstep(-0.003, 0.005, d);

  color += u_accentA * broadHalo * leftGate * profileMix(0.09, 0.04, 0.06);
  color += hotColor * innerHalo * leftGate * profileMix(0.76, 0.72, 0.78);
  color += u_glow * colorCore * profileMix(0.72, 0.34, 0.24);

  float whiteStrength = profileMix(0.10, 0.0, 0.0);
  color += vec3(1.0, 0.99, 0.91) * sharpCore * whiteStrength;

  float rightCut = smoothstep(0.001, 0.006, d);
  color = mix(color, rightBase, rightCut);

  float effectX = (d * 1257.0 + 260.0) / 320.0;
  float atlasPhase = fract(t / 12.0) * u_effectFrames;
  float atlasFrameA = floor(atlasPhase);
  float atlasFrameB = mod(atlasFrameA + 1.0, u_effectFrames);
  float atlasMix = smoothstep(0.0, 1.0, fract(atlasPhase));
  float atlasXA = (atlasFrameA + clamp(effectX, 0.0, 1.0)) / u_effectFrames;
  float atlasXB = (atlasFrameB + clamp(effectX, 0.0, 1.0)) / u_effectFrames;
  vec3 referenceA = texture(u_effect, vec2(atlasXA, uv.y)).rgb;
  vec3 referenceB = texture(u_effect, vec2(atlasXB, uv.y)).rgb;
  vec3 referenceColor = mix(referenceA, referenceB, atlasMix);
  float stripMask = smoothstep(0.0, 0.018, effectX) * (1.0 - smoothstep(0.982, 1.0, effectX));
  float referenceLeft = 1.0 - smoothstep(-0.026, -0.012, d);
  color = mix(color, referenceColor, stripMask * referenceLeft * u_hasEffect);

  // Android 端补充：16dp 圆角方框裁剪。上游用 CSS border-radius 实现，
  // 这里用 SDF 在片元里裁剪，圆角外填回卡片底色，保证与设备页卡片无缝融合。
  vec2 halfSize = u_resolution * 0.5;
  float radius = min(u_cornerRadius, min(halfSize.x, halfSize.y));
  vec2 q = abs(uv * u_resolution - halfSize) - (halfSize - radius);
  float boxSd = min(max(q.x, q.y), 0.0) + length(max(q, vec2(0.0))) - radius;
  float boxMask = 1.0 - smoothstep(-1.0, 1.0, boxSd);
  color = mix(u_cardColor, color, boxMask);

  outColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
"""
    }
}
