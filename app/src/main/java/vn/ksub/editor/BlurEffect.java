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
    private static final String FRAGMENT = "precision mediump float;\n"
            + "uniform sampler2D uTexSampler;\n"
            + "uniform vec4 uRect;\n"
            + "uniform vec2 uStep;\n"
            + "varying vec2 vUv;\n"
            + "void main() {\n"
            + "  if (vUv.x < uRect.x || vUv.y < uRect.y || vUv.x > uRect.z || vUv.y > uRect.w) {\n"
            + "    gl_FragColor = texture2D(uTexSampler, vUv); return;\n"
            + "  }\n"
            + "  vec4 sum = vec4(0.0);\n"
            + "  for (int x = -6; x <= 6; x++) for (int y = -6; y <= 6; y++)\n"
            + "    sum += texture2D(uTexSampler, vUv + vec2(float(x), float(y)) * uStep);\n"
            + "  gl_FragColor = sum / 169.0;\n"
            + "}\n";

    private final float[] area;  // trái, trên, phải, dưới, độ mờ (0..1)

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
