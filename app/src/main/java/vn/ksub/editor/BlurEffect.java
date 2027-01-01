package vn.ksub.editor;

import android.content.Context;
import android.opengl.GLES20;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.GlProgram;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.Size;
import androidx.media3.effect.BaseGlShaderProgram;
import androidx.media3.effect.GlEffect;
import androidx.media3.effect.GlShaderProgram;

/** Làm mờ một vùng chữ nhật của video khi xuất. */
final class BlurEffect implements GlEffect {
    private static final String VERTEX = "attribute vec4 aFramePosition;\n"
            + "varying vec2 vUv;\n"
            + "void main() { gl_Position = aFramePosition; vUv = aFramePosition.xy * 0.5 + 0.5; }\n";
    // Kính lỏng: khung bo tròn, mờ, mép bẻ cong hình như thấu kính, viền sáng. Đơn vị theo chiều cao khung hình.
    private static final String FRAGMENT = "precision mediump float;\n"
            + "uniform sampler2D uTexSampler;\n"
            + "uniform vec4 uRect;\n"
            + "uniform vec2 uStep;\n"
            + "uniform float uAspect;\n"  // cao / rộng
            + "uniform float uType;\n"
            + "varying vec2 vUv;\n"
            + "float box(vec2 p, vec2 b, float r) {\n"
            + "  vec2 q = abs(p) - b + r;\n"
            + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "void main() {\n"
            + "  if (uType > 0.5) {\n"
            + "    if (any(lessThan(vUv, uRect.xy)) || any(greaterThan(vUv, uRect.zw))) {\n"
            + "      gl_FragColor = texture2D(uTexSampler, vUv); return;\n"
            + "    }\n"
            + "    vec4 s = vec4(0.0);\n"
            + "    if (uType < 1.5) {\n"  // mờ mượt
            + "      for (int x = -6; x <= 6; x++) for (int y = -6; y <= 6; y++)\n"
            + "        s += texture2D(uTexSampler, vUv + vec2(float(x), float(y)) * uStep);\n"
            + "      gl_FragColor = s / 169.0;\n"
            + "    } else {\n"  // tái tạo: nội suy từ hàng điểm ảnh ngay trên và dưới vùng
            + "      float t = (vUv.y - uRect.y) / (uRect.w - uRect.y);\n"
            + "      for (int x = -4; x <= 4; x++) {\n"
            + "        float dx = float(x) * 0.004 * uAspect;\n"
            + "        s += mix(texture2D(uTexSampler, vec2(vUv.x + dx, uRect.y - 0.004)),\n"
            + "            texture2D(uTexSampler, vec2(vUv.x + dx, uRect.w + 0.004)), t);\n"
            + "      }\n"
            + "      gl_FragColor = s / 9.0;\n"
            + "    }\n"
            + "    return;\n"
            + "  }\n"
            + "  vec2 toP = vec2(1.0 / uAspect, 1.0);\n"
            + "  vec2 p = (vUv - (uRect.xy + uRect.zw) * 0.5) * toP;\n"
            + "  vec2 b = (uRect.zw - uRect.xy) * 0.5 * toP;\n"
            + "  float r = min(b.x, b.y) * 0.6;\n"
            + "  float d = box(p, b, r);\n"
            + "  if (d > 0.0) { gl_FragColor = texture2D(uTexSampler, vUv); return; }\n"
            + "  vec2 e = vec2(0.002, 0.0);\n"
            + "  vec2 n = normalize(vec2(box(p + e.xy, b, r) - box(p - e.xy, b, r),\n"
            + "      box(p + e.yx, b, r) - box(p - e.yx, b, r)) + 0.00001);\n"
            + "  float bevel = min(b.x, b.y) * 0.5;\n"
            + "  float edge = clamp(1.0 + d / bevel, 0.0, 1.0);\n"
            + "  vec2 uv = vUv - n * edge * edge * bevel * vec2(uAspect, 1.0);\n"
            + "  vec4 sum = vec4(0.0);\n"
            + "  for (int x = -6; x <= 6; x++) for (int y = -6; y <= 6; y++)\n"
            + "    sum += texture2D(uTexSampler, uv + vec2(float(x), float(y)) * uStep);\n"
            + "  vec3 color = mix(sum.rgb / 169.0, vec3(1.0), 0.1 + 0.08 * edge);\n"
            + "  float rim = smoothstep(-0.006, 0.0, d) * (0.25 + 0.55 * abs(dot(n, vec2(-0.6, 0.8))));\n"
            + "  gl_FragColor = vec4(mix(color, vec3(1.0), rim), 1.0);\n"
            + "}\n";

    private final float[] area;  // trái, trên, phải, dưới, độ mờ (0..1), loại

    BlurEffect(float[] area) { this.area = area.clone(); }

    /** Bán kính mờ tính theo chiều cao khung hình. */
    static float radius(float strength) { return 0.005f + strength * 0.045f; }

    @Override
    public GlShaderProgram toGlShaderProgram(Context context, boolean useHdr) throws VideoFrameProcessingException {
        return new Program(useHdr);
    }

    private final class Program extends BaseGlShaderProgram {
        private final GlProgram program;
        private float aspect = 1;

        Program(boolean useHdr) throws VideoFrameProcessingException {
            super(useHdr, 1);
            try {
                program = new GlProgram(VERTEX, FRAGMENT);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE);
        }

        @Override
        public Size configure(int width, int height) {
            aspect = (float) height / width;
            return new Size(width, height);
        }

        @Override
        public void drawFrame(int inputTexId, long presentationTimeUs) throws VideoFrameProcessingException {
            try {
                program.use();
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0);
                // trục y của OpenGL hướng lên
                program.setFloatsUniform("uRect", new float[] {area[0], 1 - area[3], area[2], 1 - area[1]});
                float step = radius(area[4]) / 6;
                program.setFloatsUniform("uStep", new float[] {step * aspect, step});
                program.setFloatUniform("uAspect", aspect);
                program.setFloatUniform("uType", area[5]);
                program.bindAttributesAndUniforms();
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
        }

        @Override
        public void release() throws VideoFrameProcessingException {
            super.release();
            try {
                program.delete();
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
        }
    }
}
