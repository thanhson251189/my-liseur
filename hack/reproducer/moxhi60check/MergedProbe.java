// Decisive cross-check: run the MOXHI-60 merged graph (the one the phone translates
// correctly with) through a byte-identical reimplementation of the app's Kotlin path:
//   - tokenizer: same logic as MoxhiTokenizer.kt
//   - decoder feeds: "input_ids" + 8 empty past tensors + use_cache_branch=false
//   - beam 4 via greedy-for-now (single beam is enough to see right vs wrong Vietnamese)
// If MOXHI comes out good and HACHIMI comes out bad with the same tokenizer, the
// tokenizer is fine and the QT weights expect something else.
import ai.onnxruntime.*;
import java.nio.*;
import java.text.Normalizer;
import java.util.*;
import org.json.*;

public class MergedProbe {
    static Map<String, Integer> vocab;
    static Map<Integer, String> idToPiece;
    static Map<List<String>, Integer> ranks = new HashMap<>();
    static int eosId, unkId;
    static OrtEnvironment env = OrtEnvironment.getEnvironment();

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ".";
        loadTokenizer(dir + "/60_tokenizer.json");
        String sentence = "他抬起头，看见月光下的剑冢。";
        List<Integer> ids = encode(sentence);
        System.out.println("Encode(" + ids.size() + "): " + ids.subList(0, Math.min(16, ids.size())) + "...");
        greedy(dir + "/encoder60.onnx", dir + "/decoder60.onnx", ids, 8, 72, "MOXHI-60");
    }

    static void greedy(String encPath, String decPath, List<Integer> src, int heads, int headDim, String label) throws Exception {
        try (OrtSession enc = env.createSession(encPath); OrtSession dec = env.createSession(decPath)) {
            long[] s = new long[src.size()];
            for (int i = 0; i < src.size(); i++) s[i] = src.get(i);
            OnnxTensor inputIds = OnnxTensor.createTensor(env, LongBuffer.wrap(s), new long[]{1, s.length});
            OnnxTensor attn = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[s.length]), new long[]{1, s.length});
            List<OnnxTensor> past = new ArrayList<>();
            OnnxTensor flag = OnnxTensor.createTensor(env, ByteBuffer.allocate(1), new long[]{1}, OnnxJavaType.BOOL);
            for (String name : dec.getInputNames()) {
                if (!name.startsWith("past_key_values")) continue;
                boolean isEnc = name.contains(".encoder.");
                int len = isEnc ? s.length : 0;
                past.add(OnnxTensor.createTensor(env, FloatBuffer.allocate(heads * len * headDim),
                        new long[]{1, heads, len, headDim}));
            }
            Map<String, OnnxTensor> eFeeds = new HashMap<>();
            eFeeds.put("input_ids", inputIds);
            eFeeds.put("attention_mask", attn);
            OrtSession.Result er = enc.run(eFeeds);
            OnnxTensor hidden = (OnnxTensor) er.get(0);

            List<Integer> gen = beamDecode(dec, hidden, attn, s.length);
            er.close();
            inputIds.close();
            attn.close();
            flag.close();
            for (OnnxTensor t : past) t.close();
            System.out.println(label + " => [" + decode(gen) + "]  (" + gen.size() + " tokens)");
        }
    }


    static List<Integer> beamDecode(OrtSession dec, OnnxTensor hidden, OnnxTensor attn, int srcLen) throws Exception {
        class Beam { List<Integer> tokens = new ArrayList<>(); double score; }
        List<Beam> live = new ArrayList<>();
        Beam b0 = new Beam();
        live.add(b0);
        List<Beam> done = new ArrayList<>();
        for (int step = 0; step < 64 && !live.isEmpty() && done.size() < 4; step++) {
            List<Beam> next = new ArrayList<>();
            for (Beam b : live) {
                List<Integer> prefix = new ArrayList<>();
                prefix.add(0);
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
                int i = 0;
                for (String name : dec.getInputNames()) {
                    if (!name.startsWith("past_key_values")) continue;
                    boolean isEnc = name.contains(".encoder.");
                    int len = isEnc ? srcLen : 0;
                    OnnxTensor pt = OnnxTensor.createTensor(env, FloatBuffer.allocate(8 * len * 72),
                            new long[]{1, 8, len, 72});
                    feeds.put(name, pt);
                    ps.add(pt);
                }
                float[] logits;
                try (OrtSession.Result r = dec.run(feeds)) {
                    logits = toFloats((OnnxTensor) r.get(0));
                }
                stepT.close();
                flag.close();
                for (OnnxTensor t : ps) t.close();
                int width = 24000;
                int rows = Math.max(1, logits.length / width);
                int start = (rows - 1) * width;
                Integer[] order = new Integer[width];
                for (int q = 0; q < width; q++) order[q] = q;
                final float[] lb = logits; final int bs = start;
                Arrays.sort(order, (x, y) -> Float.compare(lb[bs + y], lb[bs + x]));
                for (int q = 0; q < 4; q++) {
                    int id = order[q];
                    double logit = logits[start + id];
                    double m = -1e9; double sum = 0;
                    for (int q2 = 0; q2 < width; q2++) { double v = logits[start + q2]; if (v > m) m = v; }
                    for (int q2 = 0; q2 < width; q2++) sum += Math.exp(logits[start + q2] - m);
                    double lp = (float)(logit - m - Math.log(sum));
                    Beam nb = new Beam();
                    nb.tokens = new ArrayList<>(b.tokens);
                    nb.score = b.score + lp;
                    if (id == eosId) done.add(nb); else next.add(nb);
                }
            }
            next.sort((x, y) -> Double.compare(y.score, x.score));
            live = next.size() > 4 ? next.subList(0, 4) : next;
        }
        List<Beam> all = new ArrayList<>(done);
        all.addAll(live);
        Beam best = null; double bestS = -1e18;
        for (Beam b : all) {
            if (b.tokens.isEmpty()) continue;
            double sNorm = b.score / Math.pow(Math.max(1, b.tokens.size()), 0.6);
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
        unkId = vocab.getOrDefault(model.optString("unk_token", "<unk>"), 3);
    }

    static List<Integer> encode(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        List<Integer> ids = new ArrayList<>();
        for (String word : normalized.split("\\s+")) {
            if (word.isEmpty()) continue;
            for (String piece : bpe("\u2581" + word)) ids.add(vocab.getOrDefault(piece, unkId));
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
                out.append(piece.replace("\u2581", " "));
            }
        }
        if (bytes.size() > 0) out.append(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
        return out.toString().replaceFirst("^ ", "");
    }
}
