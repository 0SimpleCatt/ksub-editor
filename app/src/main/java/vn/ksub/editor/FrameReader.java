package vn.ksub.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Giải mã video lần lượt và lấy khung theo đúng mốc giờ của nó.
 * Không dùng getFrameAtTime vì có máy trả về khung khoá cũ hơn vài giây, làm phụ đề hiện trễ.
 */
final class FrameReader {
    interface Sink {
        /** Trả false để dừng. */
        boolean running();
        boolean want(long ms);
        void info(String line);
        /** ms: mốc cần lấy; actual: giờ thật của khung nhận được. */
        void frame(long ms, long actual, Bitmap part) throws Exception;
    }

    static void read(Context context, Uri video, float[] area, long stepMs, Sink sink) throws Exception {
        MediaMetadataRetriever info = new MediaMetadataRetriever();
        int rotation;
        try {
            info.setDataSource(context, video);
            String turn = info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            rotation = turn == null ? 0 : Integer.parseInt(turn);
        } finally {
            info.release();
        }
        float[] source = Cues.unrotate(area, rotation);
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(context, video, null);
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount() && format == null; i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                if (f.getString(MediaFormat.KEY_MIME).startsWith("video/")) {
                    format = f;
                    extractor.selectTrack(i);
                }
            }
            if (format == null) throw new IOException("Không thấy hình trong video");
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            MediaCodec.BufferInfo out = new MediaCodec.BufferInfo();
            long first = Math.max(0, extractor.getSampleTime()), next = 0;
            sink.info("video " + format + " xoay=" + rotation + " pts đầu=" + first + "us giải mã=" + codec.getName());
            boolean fed = false, done = false;
            int idle = 0;
            while (!done && sink.running()) {
                if (!fed) {
                    int in = codec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        int size = extractor.readSampleData(codec.getInputBuffer(in), 0);
                        if (size < 0) {
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            fed = true;
                        } else {
                            codec.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int index = codec.dequeueOutputBuffer(out, 10_000);
                if (index < 0) {
                    if (++idle > 1000) throw new IOException("Bộ giải mã video bị đứng");
                    continue;
                }
                idle = 0;
                done = (out.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                long ms = (out.presentationTimeUs - first) / 1000;
                Bitmap part = null;
                while (out.size > 0 && next <= ms) {
                    if (sink.want(next)) {
                        if (part == null) {
                            try (Image image = codec.getOutputImage(index)) {
                                part = crop(image, source, rotation);
                            }
                        }
                        sink.frame(next, ms, part);
                    }
                    next += stepMs;
                }
                codec.releaseOutputBuffer(index, false);
            }
        } finally {
            if (codec != null) codec.release();
            extractor.release();
        }
    }

    /** Đổi riêng vùng phụ đề từ YUV sang ảnh màu rồi xoay cho đúng chiều. */
    private static Bitmap crop(Image image, float[] area, int rotation) throws IOException {
        if (image == null || image.getFormat() != ImageFormat.YUV_420_888)
            throw new IOException("Máy không giải mã được định dạng màu của video này");
        Rect full = image.getCropRect();
        int x0 = full.left + (int) (area[0] * full.width()), y0 = full.top + (int) (area[1] * full.height());
        int w = Math.max(1, Math.min(full.right - x0, (int) ((area[2] - area[0]) * full.width())));
        int h = Math.max(1, Math.min(full.bottom - y0, (int) ((area[3] - area[1]) * full.height())));
        Image.Plane[] p = image.getPlanes();
        ByteBuffer ys = p[0].getBuffer(), us = p[1].getBuffer(), vs = p[2].getBuffer();
        int[] pixels = new int[w * h];
        for (int row = 0; row < h; row++) {
            int y = y0 + row;
            for (int col = 0; col < w; col++) {
                int x = x0 + col;
                int l = 298 * ((ys.get(y * p[0].getRowStride() + x * p[0].getPixelStride()) & 255) - 16) + 128;
                int u = (us.get(y / 2 * p[1].getRowStride() + x / 2 * p[1].getPixelStride()) & 255) - 128;
                int v = (vs.get(y / 2 * p[2].getRowStride() + x / 2 * p[2].getPixelStride()) & 255) - 128;
                pixels[row * w + col] = 0xFF000000 | clamp((l + 409 * v) >> 8) << 16
                        | clamp((l - 100 * u - 208 * v) >> 8) << 8 | clamp((l + 516 * u) >> 8);
            }
        }
        Bitmap part = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
        if (rotation == 0) return part;
        Matrix turn = new Matrix();
        turn.postRotate(rotation);
        return Bitmap.createBitmap(part, 0, 0, w, h, turn, false);
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }
}
