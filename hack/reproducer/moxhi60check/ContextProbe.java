// Manual reproducer (not linted, not part of the Gradle build): measures what the
// MoxhiMT merged ONNX graphs do when the sentence BEFORE the target is fed together
// with it, which is the question behind "context window for on-device translation".
// The Marian graphs take one source sentence, so a joint input is a guess: it may
// resolve an omitted subject, or it may translate both sentences and garble the tail.
//
// For each pair it runs three modes and prints them side by side:
//   A  target alone                     (what the app does today)
//   B  previous + target, whole reply   (what the raw model answers)
//   C  previous + target, aligned tail  (what the app would show, if the reply splits)
//
// Build the same way as Moxhi60Run/MergedProbe, and always with UTF-8 or the Chinese
// samples corrupt and every conclusion is wrong (docs/fork/moxhimt.md 8):
//   cd %LOCALAPPDATA%\Temp\opencode\moxhi60
//   javac -encoding UTF-8 -cp "onnxruntime.jar;json.jar" ^
//       "C:\Users\thanh\OneDrive\Desktop\my-liseur\hack\reproducer\moxhi60check\ContextProbe.java" ^
//       -d .
//   java -Dfile.encoding=UTF-8 -cp ".;onnxruntime.jar;json.jar;." ContextProbe . ^
//       60_tokenizer.json encoder60.onnx decoder60.onnx 60_config.json
// or for HachimiMT-30:
//   java -Dfile.encoding=UTF-8 -cp ".;onnxruntime.jar;json.jar;." ContextProbe . ^
//       hach_tokenizer.json encoder_hach.onnx decoder_hach.onnx hach_config.json
//
// The model dir must hold the tokenizer, both graphs and config.json under those names
// (the app downloads them as onnx/encoder_model_quantized.onnx etc. — see MoxhiModelFiles.kt).
import ai.onnxruntime.*;
import java.nio.*;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;
import org.json.*;

public class ContextProbe {
    static Map<String, Integer> vocab;
    static Map<Integer, String> idToPiece;
    static Map<List<String>, Integer> ranks = new HashMap<>();
    static int eosId, unkId, padId;
    static int heads, headDim;
    static OrtEnvironment env = OrtEnvironment.getEnvironment();
    static int BEAM = 4, MAX_NEW = 128;
    static final boolean DEBUG = System.getenv("PROBE_DEBUG") != null;

    // Cross-sentence cases: the target reads wrong or ambiguous without what came before.
    static String[][] CASES = {
        {"林昭推门而入，屋里空无一人。", "看见桌上有一封信，便伸手拿了起来。"},
        {"沈青竹握紧长剑，低声道：“小心，此人已有筑基期的修为。”", "不过他若想过去，必须先解决眼前的人。"},
        {"苏婉儿笑了笑，转身离开了房间。", "说完这句话，她便再也没有回来。"},
        {"叶尘从储物袋中取出一枚丹药。", "丹药散发着淡淡的清香，令人精神一振。"},
        // Control: a self-contained target with an unrelated predecessor, to see whether
        // joint input costs anything when no context is needed.
        {"窗外的雨已经停了。", "月光洒在庭院的青石板上，宛如一层薄霜。"},
    };

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ".";
        String tok = args.length > 1 ? args[1] : "60_tokenizer.json";
        String enc = args.length > 2 ? args[2] : "encoder60.onnx";
        String dec = args.length > 3 ? args[3] : "decoder60.onnx";
        String cfg = args.length > 4 ? args[4] : "60_config.json";
        loadTokenizer(dir + "/" + tok);
        JSONObject config = new JSONObject(new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(dir + "/" + cfg)), "UTF-8"));
        heads = config.optInt("decoder_attention_heads", 8);
        headDim = config.optInt("d_model", 576) / heads;
        System.out.println("tokenizer=" + tok + " graphs=" + enc + "+" + dec + " heads=" + heads + " headDim=" + headDim);
        try (OrtSession encoder = env.createSession(dir + "/" + enc);
             OrtSession decoder = env.createSession(dir + "/" + dec)) {
            // Harness self-check: the author's sample has a known-good answer
            // ("Hắn ngẩng đầu lên, nhìn thấy Kiếm Trủng dưới ánh trăng."). If this comes out
            // wrong, the probe is wrong and nothing measured below means anything.
            System.out.println("sample: " + run(encoder, decoder, "他抬起头，看见月光下的剑冢。"));
            long aTotal = 0, bTotal = 0;
            int n = 0;
            for (String[] pair : CASES) {
                String prev = pair[0], target = pair[1];
                System.out.println("\n=== prev: " + prev);
                System.out.println("    target: " + target);
                long t0 = System.nanoTime();
                String alone = run(encoder, decoder, target);
                long msA = (System.nanoTime() - t0) / 1_000_000;
                long t1 = System.nanoTime();
                String joint = run(encoder, decoder, prev + " " + target);
                long msB = (System.nanoTime() - t1) / 1_000_000;
                aTotal += msA; bTotal += msB; n++;
                System.out.println("  A alone        (" + msA + " ms): " + alone);
                System.out.println("  B joint whole  (" + msB + " ms): " + joint);
                List<String> parts = split(joint);
                int expected = countSentences(prev + " " + target);
                System.out.println("  C reply parts=" + parts.size() + " expected=" + expected
                    + (parts.size() == expected ? "  [aligned]" : "  [ALIGN-FAIL]")
                    + (parts.isEmpty() ? "" : "\n    tail: " + parts.get(parts.size() - 1)));
            }
            System.out.println("\nmean ms/sentence: alone=" + (aTotal / n) + " joint=" + (bTotal / n));
        }
    }

    static String run(OrtSession encoder, OrtSession decoder, String text) throws Exception {
        List<Integer> src = bound(encode(text));
        long[] s = new long[src.size()];
        for (int i = 0; i < src.size(); i++) s[i] = src.get(i);
        OnnxTensor inputIds = OnnxTensor.createTensor(env, LongBuffer.wrap(s), new long[]{1, s.length});
        OnnxTensor attn = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[s.length]), new long[]{1, s.length});
        OrtSession.Result er = encoder.run(Map.of("input_ids", inputIds, "attention_mask", attn));
        OnnxTensor hidden = (OnnxTensor) er.get(0);
        if (DEBUG) System.out.println("  src tokens=" + src.size() + " hidden=" + Arrays.toString(((TensorInfo) hidden.getInfo()).getShape()));
        List<Integer> out = beamDecode(decoder, hidden, attn, s.length);
        er.close();
        attn.close();
        inputIds.close();
        return decode(out);
    }

    // Same 512-position cap the app applies (MoxhiOnnxTranslator.boundToPositions).
    static List<Integer> bound(List<Integer> ids) {
        return ids.size() <= 512 ? ids : new ArrayList<>(ids.subList(0, 511));
    }

    static List<String> split(String text) {
        List<String> parts = new ArrayList<>();
        Matcher m = Pattern.compile("[^。！？…\\n]*[。！？…]”?\\s*|[^。！？…\\n]+\\s*$").matcher(text.trim());
        while (m.find()) {
            String part = m.group().trim();
            if (!part.isEmpty()) parts.add(part);
        }
        return parts;
    }

    static int countSentences(String text) {
        return split(text).size();
    }

    static List<Integer> beamDecode(OrtSession dec, OnnxTensor hidden, OnnxTensor attn, int srcLen) throws Exception {
        class Beam { List<Integer> tokens; double score; Beam(List<Integer> t, double s) { tokens = t; score = s; } }
        List<Beam> live = new ArrayList<>(List.of(new Beam(List.of(), 0)));
        List<Beam> done = new ArrayList<>();
        for (int step = 0; step < MAX_NEW && !live.isEmpty() && done.size() < BEAM; step++) {
            List<Beam> next = new ArrayList<>();
            for (Beam b : live) {
                List<Integer> prefix = new ArrayList<>();
                prefix.add(padId);
                prefix.addAll(b.tokens);
                long[] p = new long[prefix.size()];
                for (int i = 0; i < prefix.size(); i++) p[i] = prefix.get(i);
                OnnxTensor stepT = OnnxTensor.createTensor(env, LongBuffer.wrap(p), new long[]{1, p.length});
                Map<String, OnnxTensor> feeds = new HashMap<>();
                feeds.put("input_ids", stepT);
                feeds.put("encoder_hidden_states", hidden);
                feeds.put("encoder_attention_mask", attn);
                OnnxTensor flag = OnnxTensor.createTensor(env, ByteBuffer.allocate(1), new long[]{1}, OnnxJavaType.BOOL);
                feeds.put("use_cache_branch", flag);
                List<OnnxTensor> ps = new ArrayList<>();
                for (String name : dec.getInputNames()) {
                    if (!name.startsWith("past_key_values")) continue;
                    boolean isEnc = name.contains(".encoder.");
                    int len = isEnc ? srcLen : 0;
                    OnnxTensor pt = OnnxTensor.createTensor(env, FloatBuffer.allocate(heads * len * headDim),
                            new long[]{1, heads, len, headDim});
                    feeds.put(name, pt);
                    ps.add(pt);
                }
                float[] logits;
                long[] outShape;
                String outType;
                try (OrtSession.Result r = dec.run(feeds)) {
                    OnnxTensor out = (OnnxTensor) r.get(0);
                    logits = toFloats(out);
                    TensorInfo info = (TensorInfo) out.getInfo();
                    outShape = info.getShape();
                    outType = String.valueOf(info.type);
                }
                stepT.close();
                flag.close();
                for (OnnxTensor t : ps) t.close();
                int width = 24000;
                int rows = Math.max(1, logits.length / width);
                int start = (rows - 1) * width;
                double max = -1e9, sum = 0;
                for (int q = 0; q < width; q++) max = Math.max(max, logits[start + q]);
                for (int q = 0; q < width; q++) sum += Math.exp(logits[start + q] - max);
                Integer[] order = new Integer[width];
                for (int q = 0; q < width; q++) order[q] = q;
                final float[] lb = logits; final int bs = start;
                Arrays.sort(order, (x, y) -> Float.compare(lb[bs + y], lb[bs + x]));
                if (DEBUG && step == 0 && b.tokens.isEmpty()) {
                    System.out.println("    dec inputs=" + dec.getInputNames());
                    System.out.println("    dec outputs=" + dec.getOutputNames() + " shape=" + Arrays.toString(outShape)
                        + " type=" + outType + " values=" + logits.length + " rows=" + rows);
                    System.out.println("    ids: pad=" + padId + " eos=" + eosId + " unk=" + unkId);
                    for (int q = 0; q < 5; q++) {
                        System.out.println("    top" + q + " id=" + order[q] + " piece=[" + idToPiece.get(order[q])
                            + "] logit=" + logits[start + order[q]]);
                    }
                }
                // Exactly MoxhiBeamSearch.expand: an emitted eos finishes the beam WITHOUT
                // carrying the token, and the live hypotheses are sorted across all beams.
                List<Beam> candidates = new ArrayList<>();
                for (int q = 0; q < BEAM; q++) {
                    int id = order[q];
                    // Log-softmax the way the app does: subtract the max before
                    // the log, or the top token itself scores log(0) = -infinity.
                    double lp = logits[start + id] - max - Math.log(sum);
                    if (id == eosId) {
                        done.add(new Beam(b.tokens, b.score + lp));
                    } else {
                        List<Integer> t = new ArrayList<>(b.tokens);
                        t.add(id);
                        candidates.add(new Beam(t, b.score + lp));
                    }
                }
                next.addAll(candidates);
            }
            // The width is applied across all beams, as in the Kotlin expand().
            next.sort((x, y) -> Double.compare(y.score, x.score));
            live = next.size() > BEAM ? new ArrayList<>(next.subList(0, BEAM)) : next;
        }
        List<Beam> all = new ArrayList<>(done);
        all.addAll(live);
        Beam best = null; double bestS = -1e18;
        for (Beam b : all) {
            // MoxhiBeam.normalizedScore(): the cumulative score over (len+1)^0.6.
            double sNorm = b.score / Math.pow(b.tokens.size() + 1.0, 0.6);
            if (sNorm > bestS) { bestS = sNorm; best = b; }
        }
        return best == null ? List.of() : best.tokens;
    }

    static float[] toFloats(OnnxTensor t) {
        FloatBuffer fb = t.getFloatBuffer().duplicate();
        float[] out = new float[fb.remaining()];
        fb.get(out);
        return out;
    }

    // ---- same tokenizer as MoxhiTokenizer.kt ----
    static void loadTokenizer(String path) throws Exception {
        JSONObject model = new JSONObject(new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)), "UTF-8")).getJSONObject("model");
        vocab = new HashMap<>();
        JSONObject v = model.getJSONObject("vocab");
        for (String k : v.keySet()) vocab.put(k, v.getInt(k));
        idToPiece = new HashMap<>();
        for (Map.Entry<String, Integer> e : vocab.entrySet()) idToPiece.put(e.getValue(), e.getKey());
        JSONArray merges = model.getJSONArray("merges");
        for (int i = 0; i < merges.length(); i++) {
            Object e = merges.get(i);
            String a, b;
            if (e instanceof JSONArray) { a = ((JSONArray) e).getString(0); b = ((JSONArray) e).getString(1); }
            else { String[] pr = e.toString().split(" ", 2); a = pr[0]; b = pr[1]; }
            ranks.put(List.of(a, b), i);
        }
        eosId = vocab.get("</s>");
        padId = vocab.getOrDefault("<pad>", 0);
        unkId = vocab.getOrDefault(model.optString("unk_token", "<unk>"), 3);
    }

    static List<Integer> encode(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        List<Integer> ids = new ArrayList<>();
        for (String word : normalized.split("\\s+")) {
            if (word.isEmpty()) continue;
            for (String piece : bpe("▁" + word)) ids.add(vocab.getOrDefault(piece, unkId));
        }
        ids.add(eosId);
        return ids;
    }

    static List<String> bpe(String word) {
        List<String> symbols = new ArrayList<>();
        int i = 0;
        while (i < word.length()) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            String ch = new String(Character.toChars(cp));
            if (vocab.containsKey(ch)) symbols.add(ch);
            else for (byte b : ch.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                symbols.add(String.format("<0x%02X>", b & 0xFF));
        }
        while (symbols.size() > 1) {
            int bestRank = Integer.MAX_VALUE, bestIndex = -1;
            for (int at = 0; at < symbols.size() - 1; at++) {
                Integer r = ranks.get(List.of(symbols.get(at), symbols.get(at + 1)));
                if (r != null && r < bestRank) { bestRank = r; bestIndex = at; }
            }
            if (bestIndex < 0) break;
            String first = symbols.get(bestIndex), second = symbols.get(bestIndex + 1);
            List<String> merged = new ArrayList<>();
            int at = 0;
            while (at < symbols.size()) {
                if (at < symbols.size() - 1 && symbols.get(at).equals(first) && symbols.get(at + 1).equals(second)) {
                    merged.add(first + second); at += 2;
                } else { merged.add(symbols.get(at)); at++; }
            }
            symbols = merged;
        }
        return symbols;
    }

    static String decode(List<Integer> ids) {
        StringBuilder out = new StringBuilder();
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        for (int id : ids) {
            if (id == eosId) break;
            String piece = idToPiece.get(id);
            if (piece == null) continue;
            if (piece.length() == 6 && piece.startsWith("<0x") && piece.endsWith(">")) {
                bytes.write(Integer.parseInt(piece.substring(3, 5), 16));
            } else {
                if (bytes.size() > 0) { out.append(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)); bytes.reset(); }
                if (piece.equals("<pad>") || piece.equals("<s>")) continue;
                out.append(piece.replace("▁", " "));
            }
        }
        if (bytes.size() > 0) out.append(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
        return out.toString().replaceFirst("^ ", "");
    }
}
