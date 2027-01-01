//! Lõi Vietsub: ghép kết quả OCR thành câu, đọc/ghi SRT, chỉnh giọng Piper và trộn vào timeline.

#[derive(Debug, Clone, PartialEq)]
pub struct Cue {
    pub start_ms: u64,
    pub end_ms: u64,
    pub text: String,
}

/// Tỉ lệ ký tự khác nhau (khoảng cách Levenshtein), 0 = giống hệt.
fn difference(a: &str, b: &str) -> f32 {
    let b: Vec<char> = b.chars().collect();
    let mut row: Vec<usize> = (0..=b.len()).collect();
    let mut n = 0;
    for (i, x) in a.chars().enumerate() {
        n = i + 1;
        let mut diag = row[0];
        row[0] = i + 1;
        for (j, y) in b.iter().enumerate() {
            let next = (diag + usize::from(x != *y)).min(row[j] + 1).min(row[j + 1] + 1);
            diag = row[j + 1];
            row[j + 1] = next;
        }
    }
    row[b.len()] as f32 / n.max(b.len()).max(1) as f32
}

/// Bỏ dấu câu rồi so: gần giống, hoặc chỉ thừa vài chữ rác ở đầu/cuối.
fn same_line(a: &str, b: &str) -> bool {
    let clean = |s: &str| s.chars().filter(|c| c.is_alphanumeric()).collect::<String>();
    let (a, b) = (clean(a), clean(b));
    let (short, long) = if a.chars().count() <= b.chars().count() { (&a, &b) } else { (&b, &a) };
    let n = short.chars().count();
    difference(&a, &b) <= 0.25 || (n >= 4 && long.chars().count() - n <= 3 && long.contains(short.as_str()))
}

/// "一" ở đầu hay "一", "人" ở cuối thường là vệt nền; bỏ nếu có khung khác đọc ra đúng câu không có nó.
fn without_junk(best: &str, votes: &[(String, u64)]) -> String {
    let cut = [best.strip_prefix('一'), best.strip_suffix('一'), best.strip_suffix('人'), best.strip_prefix('「')];
    cut.into_iter().flatten().find(|c| votes.iter().any(|v| v.0 == *c)).unwrap_or(best).to_string()
}

/// Bỏ ký hiệu rác OCR đọc từ nền ở đầu câu và biểu tượng ở cuối; giữ ngoặc mở, dấu "…".
fn clean_edges(s: &str) -> &str {
    s.trim_start_matches(|c: char| !c.is_alphanumeric() && !"「《（“【(…\"".contains(c))
        .trim_end_matches(|c: char| c >= '\u{1F300}')
        .trim()
}

/// "了" ở cuối câu hay bị đọc thành "7" khi đứng sau chữ Hán.
fn fix_le(s: &str) -> String {
    match s.strip_suffix('7') {
        Some(head) if head.ends_with(|c| ('\u{4E00}'..='\u{9FFF}').contains(&c)) => format!("{head}了"),
        _ => s.to_string(),
    }
}

/// frames: (thời điểm ms, "chữ" hoặc "chữ\tđộ tin cậy"), cách đều nhau step_ms.
/// Chữ của câu là bản được cộng điểm tin cậy nhiều nhất trong các khung.
pub fn frames_to_cues(frames: &[(u64, &str)], step_ms: u64) -> Vec<Cue> {
    let mut cues: Vec<Cue> = Vec::new();
    let mut votes: Vec<(String, u64)> = Vec::new();
    for &(t, raw) in frames {
        let (text, score) = raw.split_once('\t').unwrap_or((raw, "1"));
        let (text, score) = (clean_edges(text.trim()), score.trim().parse().unwrap_or(1));
        // shortcut: 1–2 chữ Latin đứng riêng coi là rác nền ("E", "ON"), nên câu "OK" thật cũng mất; phim có tiếng Anh thì phải xét thêm.
        let latin_junk = text.len() <= 2 && text.bytes().all(|b| b.is_ascii_alphabetic());
        if latin_junk || !text.chars().any(char::is_alphanumeric) {
            continue;
        }
        match cues.last_mut() {
            // cùng một câu: chữ gần giống và chỉ ngắt quãng rất ngắn
            Some(c) if t <= c.end_ms + (step_ms / 2).max(300) && same_line(&c.text, text) => {
                c.end_ms = t + step_ms;
                match votes.iter_mut().find(|v| v.0 == text) {
                    Some(v) => v.1 += score,
                    None => votes.push((text.to_string(), score)),
                }
                if let Some(best) = votes.iter().max_by_key(|v| v.1) {
                    c.text = without_junk(&best.0, &votes);
                }
            }
            _ => {
                votes = vec![(text.to_string(), score)];
                cues.push(Cue { start_ms: t, end_ms: t + step_ms, text: text.to_string() });
            }
        }
    }
    // lấy khung dày thì chữ chỉ loé dưới 0,3 giây là nhiễu lúc chuyển cảnh
    if step_ms < 200 {
        cues.retain(|c| c.end_ms - c.start_ms >= 300);
        // khung đọc hỏng chen giữa làm một câu bị tách đôi: ghép lại, giữ chữ của đoạn dài hơn
        cues.dedup_by(|next, prev| {
            let same = next.start_ms <= prev.end_ms + 300 && same_line(&prev.text, &next.text);
            if same {
                if next.end_ms - next.start_ms > prev.end_ms - prev.start_ms {
                    prev.text = std::mem::take(&mut next.text);
                }
                prev.end_ms = next.end_ms;
            }
            same
        });
    }
    for c in &mut cues {
        c.text = fix_le(&c.text);
    }
    cues
}

fn stamp(ms: u64) -> String {
    format!("{:02}:{:02}:{:02},{:03}", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
}

pub fn to_srt(cues: &[Cue]) -> String {
    cues.iter()
        .enumerate()
        .map(|(i, c)| format!("{}\n{} --> {}\n{}\n\n", i + 1, stamp(c.start_ms), stamp(c.end_ms), c.text))
        .collect()
}

fn parse_stamp(s: &str) -> Option<u64> {
    let (hms, ms) = s.trim().split_once([',', '.'])?;
    let mut total = 0u64;
    for part in hms.split(':') {
        total = total.checked_mul(60)?.checked_add(part.parse().ok()?)?;
    }
    total.checked_mul(1000)?.checked_add(ms.parse().ok()?)
}

/// Đọc SRT người dùng nhập vào; khối hỏng thì báo lỗi, không âm thầm bỏ câu.
pub fn parse_srt(input: &str) -> Result<Vec<Cue>, String> {
    let clean = input.trim_start_matches('\u{feff}').replace('\r', "");
    let mut cues = Vec::new();
    for block in clean.split("\n\n").filter(|b| !b.trim().is_empty()) {
        let mut lines = block.trim().lines().skip_while(|l| !l.contains("-->"));
        let cue = lines.next().and_then(|l| {
            let (a, b) = l.split_once("-->")?;
            let (start_ms, end_ms) = (parse_stamp(a)?, parse_stamp(b)?);
            let text = lines.collect::<Vec<_>>().join(" ");
            (start_ms < end_ms && !text.is_empty()).then_some(Cue { start_ms, end_ms, text })
        });
        cues.push(cue.ok_or_else(|| format!("SRT lỗi ở khối: {}", block.trim()))?);
    }
    Ok(cues)
}

/// Tốc độ yêu cầu Piper đọc để sau khi nâng giọng (pitch > 1) câu vẫn vừa khoảng trống.
/// natural_secs: độ dài khi Piper đọc ở tốc độ 1.0.
pub fn piper_speed(natural_secs: f32, room_secs: f32, pitch: f32) -> f32 {
    let tempo = (natural_secs / room_secs.max(0.1)).clamp(1.0, 1.6);
    tempo / pitch
}

/// Nâng giọng cho giống trẻ em bằng cách lấy mẫu lại (ratio 1.25 = cao và nhanh hơn 25%).
pub fn raise_pitch(samples: &[f32], ratio: f32) -> Vec<f32> {
    let len = (samples.len() as f32 / ratio) as usize;
    (0..len)
        .map(|i| {
            let pos = i as f32 * ratio;
            let k = pos as usize;
            let a = samples[k.min(samples.len() - 1)];
            let b = samples[(k + 1).min(samples.len() - 1)];
            a + (b - a) * pos.fract()
        })
        .collect()
}

/// Mỗi dòng "ms\tchữ" là một khung hình đã OCR; trả về SRT.
pub fn tsv_to_srt(tsv: &str, step_ms: u64) -> String {
    let mut frames: Vec<(u64, &str)> = tsv
        .lines()
        .filter_map(|l| l.split_once('\t'))
        .filter_map(|(t, text)| Some((t.parse().ok()?, text)))
        .collect();
    frames.sort_by_key(|f| f.0);
    to_srt(&frames_to_cues(&frames, step_ms))
}

/// Cộng một câu đã đọc vào track giọng tại mốc start_ms.
pub fn mix_at(track: &mut [f32], clip: &[f32], start_ms: u64, sample_rate: u32) {
    let at = (start_ms * sample_rate as u64 / 1000) as usize;
    for (out, s) in track.iter_mut().skip(at).zip(clip) {
        *out = (*out + s).clamp(-1.0, 1.0);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ocr_frames_become_cues() {
        let f = [(0, "师父我们走吧"), (200, "师父我们走叭"), (400, ""), (600, "小心"), (800, "你是谁")];
        let c = frames_to_cues(&f, 200);
        assert_eq!(c.len(), 3);
        assert_eq!((c[0].start_ms, c[0].end_ms), (0, 400));
    }

    #[test]
    fn best_text_wins_and_blips_drop() {
        let f = [(0, "了誓要杀出一片天\t94"), (100, "誓要杀出一片天\t96"), (200, "誓要杀出一片天\t90"),
            (300, "誓要杀出一片天，人\t80"), (900, "菜\t70")];
        let c = frames_to_cues(&f, 100);
        assert_eq!(c.len(), 1);
        assert_eq!((c[0].text.as_str(), c[0].end_ms), ("誓要杀出一片天", 400));
    }

    #[test]
    fn junk_edge_char_is_dropped_only_with_evidence() {
        let c = frames_to_cues(&[(0, "一我养大\t95"), (100, "一我养大\t95"), (200, "我养大\t90")], 100);
        assert_eq!(c[0].text, "我养大");
        let c = frames_to_cues(&[(0, "一个孩子\t95"), (100, "一个孩子\t95"), (200, "一个孩子\t90")], 100);
        assert_eq!(c[0].text, "一个孩子");
    }

    #[test]
    fn line_split_by_a_blip_is_joined() {
        let f = [(0, "誓要带着兄弟们杀出一片天"), (100, "誓要带着兄弟们杀出一片天"), (200, "誓要带着兄弟们杀出一片天"),
            (300, "的兄弟们"), (400, "要带着兄弟们杀出一片天"), (500, "要带着兄弟们杀出一片天"), (600, "要带着兄弟们杀出一片天")];
        let c = frames_to_cues(&f[..], 100);
        assert_eq!(c.len(), 1);
        assert_eq!((c[0].text.as_str(), c[0].end_ms), ("誓要带着兄弟们杀出一片天", 700));
    }

    #[test]
    fn latin_junk_dropped_and_le_fixed() {
        let c = frames_to_cues(&[(0, "ON\t61"), (500, "E\t64"), (1000, "对7\t99"), (2000, "编号17\t99")], 500);
        let t: Vec<&str> = c.iter().map(|c| c.text.as_str()).collect();
        assert_eq!(t, ["对了", "编号17"]);
    }

    #[test]
    fn edge_symbols_are_stripped() {
        assert_eq!(clean_edges("/一个人"), "一个人");
        assert_eq!(clean_edges("🔥前天😊"), "前天");
        assert_eq!(clean_edges("」我们离不开你！"), "我们离不开你！");
        assert_eq!(clean_edges("「好」"), "「好」");
    }

    #[test]
    fn tsv_frames_become_srt() {
        let srt = tsv_to_srt("500\t走吧\n0\t走吧\n1000\t\nhỏng\n", 500);
        assert_eq!(srt, "1\n00:00:00,000 --> 00:00:01,000\n走吧\n\n");
    }

    #[test]
    fn srt_round_trip_and_errors() {
        let c = vec![Cue { start_ms: 3_661_500, end_ms: 3_662_000, text: "Chào sư phụ".into() }];
        assert_eq!(parse_srt(&to_srt(&c)).unwrap(), c);
        assert_eq!(parse_srt(&format!("\u{feff}{}", to_srt(&c).replace('\n', "\r\n"))).unwrap(), c);
        assert!(parse_srt("1\nhỏng\nchữ").is_err());
    }

    #[test]
    fn voice_fits_and_mixes() {
        assert!((piper_speed(1.0, 5.0, 1.25) - 0.8).abs() < 1e-6);
        assert!((piper_speed(10.0, 1.0, 1.0) - 1.6).abs() < 1e-6);
        assert_eq!(raise_pitch(&[0.0; 1000], 1.25).len(), 800);
        assert!(raise_pitch(&[], 1.25).is_empty());
        let mut t = vec![0.0; 10];
        mix_at(&mut t, &[0.8, 0.8], 9, 1000);
        mix_at(&mut t, &[0.8], 9, 1000);
        mix_at(&mut t, &[0.5], 50, 1000);
        assert_eq!(t[9], 1.0);
    }
}

#[cfg(target_os = "android")]
mod android {
    use jni::objects::{JClass, JFloatArray, JString};
    use jni::sys::{jfloat, jfloatArray, jstring};
    use jni::JNIEnv;

    #[no_mangle]
    pub extern "system" fn Java_vn_ksub_editor_Voice_speed(_: JNIEnv, _: JClass, natural: jfloat, room: jfloat, pitch: jfloat) -> jfloat {
        super::piper_speed(natural, room, pitch)
    }

    #[no_mangle]
    pub extern "system" fn Java_vn_ksub_editor_Voice_raise(mut env: JNIEnv, _: JClass, samples: JFloatArray, ratio: jfloat) -> jfloatArray {
        let mut input = vec![0f32; env.get_array_length(&samples).unwrap_or(0) as usize];
        if env.get_float_array_region(&samples, 0, &mut input).is_err() {
            input.clear();
        }
        let out = super::raise_pitch(&input, ratio);
        match env.new_float_array(out.len() as i32) {
            Ok(array) => {
                let _ = env.set_float_array_region(&array, 0, &out);
                array.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        }
    }

    /// Trả về "OK\n<srt đã chuẩn hoá>" hoặc "ERR\n<lý do>".
    #[no_mangle]
    pub extern "system" fn Java_vn_ksub_editor_MainActivity_checkSrt(mut env: JNIEnv, _: JClass, input: JString) -> jstring {
        let out = match env.get_string(&input) {
            Ok(s) => match super::parse_srt(&String::from(s)) {
                Ok(cues) => format!("OK\n{}", super::to_srt(&cues)),
                Err(e) => format!("ERR\n{e}"),
            },
            Err(e) => format!("ERR\n{e}"),
        };
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    }

    #[no_mangle]
    pub extern "system" fn Java_vn_ksub_editor_MainActivity_framesToSrt(mut env: JNIEnv, _: JClass, tsv: JString, step_ms: jni::sys::jint) -> jstring {
        let out = env.get_string(&tsv).map(|s| super::tsv_to_srt(&String::from(s), step_ms as u64)).unwrap_or_default();
        env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
    }
}
