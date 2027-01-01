package vn.ksub.editor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.ChannelMixingAudioProcessor;
import androidx.media3.common.audio.ChannelMixingMatrix;
import androidx.media3.effect.BitmapOverlay;
import androidx.media3.effect.OverlayEffect;
import androidx.media3.effect.OverlaySettings;
import androidx.media3.effect.TextOverlay;
import androidx.media3.effect.TextureOverlay;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;
import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** Ghi phụ đề lên hình bằng bộ mã hoá của máy. Phải gọi từ luồng giao diện. */
final class Burner {
    static Transformer start(Context context, Uri video, String output, int width, int height,
            List<long[]> times, List<String> texts, float[] style, List<float[]> blurs, float volume, Uri voice, float voiceGain, Uri music, float musicGain,
            Bitmap title, float[] at, float speed, Consumer<Exception> done) {
        int size = Math.max(10, Math.round(style[2] * height));
        int perLine = perLine(width, size);
        OverlaySettings settings = new OverlaySettings.Builder()
                .setBackgroundFrameAnchor(2 * style[0] - 1, 1 - 2 * style[1])  // toạ độ -1..1, trục y hướng lên
                .setOverlayFrameAnchor(0f, 0f)
                .build();
        TextOverlay overlay = new TextOverlay() {
            @Override
            public SpannableString getText(long timeUs) {
                long t = timeUs / 1000;
                for (int i = 0; i < times.size(); i++) {
                    if (t < times.get(i)[0] || t >= times.get(i)[1]) continue;
                    SpannableString s = new SpannableString(wrap(texts.get(i), perLine));
                    int flag = Spanned.SPAN_INCLUSIVE_EXCLUSIVE;
                    s.setSpan(new AbsoluteSizeSpan(size), 0, s.length(), flag);
                    s.setSpan(new ForegroundColorSpan(Color.WHITE), 0, s.length(), flag);
                    s.setSpan(new BackgroundColorSpan(0xA0000000), 0, s.length(), flag);
                    return s;
                }
                return new SpannableString(" ");  // chuỗi rỗng sẽ tạo ảnh rộng 0 và lỗi
            }

            @Override
            public OverlaySettings getOverlaySettings(long timeUs) {
                return settings;
            }
        };
        ImmutableList.Builder<Effect> video_ = ImmutableList.builder();
        for (float[] blur : blurs) video_.add(new BlurEffect(blur));  // làm mờ trước để chữ Việt nằm đè lên
        ImmutableList.Builder<TextureOverlay> layers = ImmutableList.builder();
        layers.add(overlay);
        if (title != null) layers.add(new BitmapOverlay() {
            @Override
            public Bitmap getBitmap(long timeUs) { return title; }

            @Override
            public OverlaySettings getOverlaySettings(long timeUs) {
                float x = at[0], y = at[1];
                if (speed > 0) {  // 0 = đứng yên
                    x = Cues.bounce(x, title.getWidth() / 2f / width, TitleView.SPEED_X * speed, timeUs / 1e6f);
                    y = Cues.bounce(y, title.getHeight() / 2f / height, TitleView.SPEED_Y * speed, timeUs / 1e6f);
                }
                return new OverlaySettings.Builder().setBackgroundFrameAnchor(2 * x - 1, 1 - 2 * y)
                        .setOverlayFrameAnchor(0f, 0f).build();
            }
        });
        video_.add(new OverlayEffect(layers.build()));
        boolean extra = voice != null || music != null;
        Effects effects = new Effects(gain(volume > 0 || extra ? volume : 1), video_.build());
        Transformer transformer = new Transformer.Builder(context)
                .addListener(new Transformer.Listener() {
                    @Override
                    public void onCompleted(Composition composition, ExportResult result) {
                        done.accept(null);
                    }

                    @Override
                    public void onError(Composition composition, ExportResult result, ExportException error) {
                        done.accept(error);
                    }
                })
                .build();
        EditedMediaItem film = new EditedMediaItem.Builder(MediaItem.fromUri(video)).setEffects(effects)
                .setRemoveAudio(volume <= 0 && !extra).build();
        if (!extra) {
            transformer.start(film, output);
        } else {
            // thuyết minh và nhạc nền là các rãnh riêng trộn với tiếng gốc; video câm vẫn cần rãnh tiếng
            List<EditedMediaItemSequence> tracks = new ArrayList<>();
            tracks.add(new EditedMediaItemSequence(Collections.singletonList(film)));
            if (voice != null) tracks.add(new EditedMediaItemSequence(Collections.singletonList(sound(voice, voiceGain))));
            if (music != null)  // lặp lại cho đủ dài video
                tracks.add(new EditedMediaItemSequence(Collections.singletonList(sound(music, musicGain)), true));
            transformer.start(new Composition.Builder(tracks).experimentalSetForceAudioTrack(true).build(), output);
        }
        return transformer;
    }

    private static EditedMediaItem sound(Uri uri, float volume) {
        return new EditedMediaItem.Builder(MediaItem.fromUri(uri)).setRemoveVideo(true)
                .setEffects(new Effects(gain(volume), ImmutableList.of())).build();
    }

    private static ImmutableList<AudioProcessor> gain(float volume) {
        if (volume >= 1) return ImmutableList.of();
        ChannelMixingAudioProcessor mixer = new ChannelMixingAudioProcessor();
        for (int channels = 1; channels <= 8; channels++)
            mixer.putChannelMixingMatrix(ChannelMixingMatrix.create(channels, channels).scaleBy(volume));
        return ImmutableList.of(mixer);
    }

    static int perLine(int width, float size) {
        return Math.max(12, (int) (width * 0.9f / (size * 0.55f)));
    }

    static String wrap(String text, int perLine) {
        StringBuilder out = new StringBuilder();
        int length = 0;
        for (String word : text.split(" ")) {
            if (length > 0 && length + word.length() + 1 > perLine) { out.append('\n'); length = 0; }
            else if (length > 0) { out.append(' '); length++; }
            out.append(word);
            length += word.length();
        }
        return out.toString();
    }
}
