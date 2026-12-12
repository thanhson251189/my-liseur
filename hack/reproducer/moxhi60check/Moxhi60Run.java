// Diagnosing the fork's HachimiMT-60-QT integration (MY_CHANGES.md, mymoxhimt).
// Greedy-decodes one sentence, two protocols:
//   A = what the fork currently does: feed the whole prefix to decoder_model.onnx every step.
//   B = the exporter's protocol (DungxND/VBookMT OnnxDecodeEngine): first step [start] into
//       decoder_model.onnx, then one new token per step into decoder_with_past_model.onnx
//       with the 8-tensor cache threaded through.
// Handles both fp32 (q8 folder) and fp16 graphs.
//
// Run (JDK 17+):
//   java --class-path "onnxruntime.jar;json.jar" Moxhi60Run.java <dir> <enc> <decFirst> <decPast|-> <tokenizer.json>
import ai.onnxruntime.*;
import java.nio.*;
import java.text.Normalizer;
import java.util.*;
import org.json.*;

public class Moxhi60Run {
    static final int BEAM = 4;
    static final double ALPHA = 0.6;
    static Map<String, Integer> vocab;
    static Map<Integer, String> idToPiece;
    static Map<List<String>, Integer> ranks = new HashMap<>();
    static boolean byteFallback = true;
    static int eosId, unkId;
    static int[] keepIds;
    static OrtEnvironment env = OrtEnvironment.getEnvironment();

    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ".";
        String encPath = argOr(args, 1, dir + "/encoder_hach60.onnx");
        String decPath = argOr(args, 2, dir + "/decoder_hach60.onnx");
        String pastPath = argOr(args, 3, dir + "/decoder_past_hach60.onnx");
        String tokPath = argOr(args, 4, dir + "/60_tokenizer.json");
        if (new java.io.File(argOr(args, 5, "x")).isFile()) tokPath = args[5];
        loadTokenizer(tokPath);
        loadTrim(dir + "/hach60_trim.json");

        String sentence = args.length > 6 ? args[6] : "他抬头看向远处的山门。";
        System.out.println("Nguoi dung: " + sentence);

        try (OrtSession enc = session(encPath);
             OrtSession decFirst = session(decPath)) {

            List<Integer> src = encode(sentence, true);
            System.out.println("Encode ids (" + src.size() + "): " + src.subList(0, Math.min(12, src.size())) + " ...");
            long[] srcArr = new long[src.size()];
            for (int i = 0; i < src.size(); i++) srcArr[i] = src.get(i);

            OnnxTensor inputIds = OnnxTensor.createTensor(env, LongBuffer.wrap(srcArr), new long[]{1, srcArr.length});
            OnnxTensor attnMask = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[srcArr.length]), new long[]{1, srcArr.length});
            // Keep the encoder result open: ORT frees values with the result wrapper, and the fp16
            // graphs must see the hidden tensor in its original float16 dtype.
            OrtSession.Result er = enc.run(Map.of("input_ids", inputIds, "attention_mask", attnMask));
            OnnxTensor hiddenT = (OnnxTensor) er.get(0);
            System.out.println("hidden type=" + hiddenT.getInfo().type + " shape=" + Arrays.toString(hiddenT.getInfo().getShape()));
            inputIds.close();

            System.out.println("\n===== A: recompute prefix, first-step graph only =====");
            String textA = runA(decFirst, hiddenT, attnMask);
            System.out.println("KET_QUA_A=[" + textA + "]");
            java.nio.file.Files.writeString(java.nio.file.Path.of(dir, "resultA.txt"), textA, java.nio.charset.StandardCharsets.UTF_8);

            System.out.println("\n===== C: recompute + app beam-4 =====");
            String textC = runBeam(decFirst, hiddenT, attnMask);
            System.out.println("KET_QUA_C=[" + textC + "]");
            java.nio.file.Files.writeString(java.nio.file.Path.of(dir, "resultC.txt"), textC, java.nio.charset.StandardCharsets.UTF_8);

            if (pastPath != null && !pastPath.equals("-") && new java.io.File(pastPath).isFile()) {
                try (OrtSession decPast = session(pastPath)) {
                    System.out.println("\n===== B: exporter cache protocol =====");
                    String textB = runB(decFirst, decPast, hiddenT, attnMask);
                    System.out.println("KET_QUA_B=[" + textB + "]");
                    java.nio.file.Files.writeString(java.nio.file.Path.of(dir, "resultB.txt"), textB, java.nio.charset.StandardCharsets.UTF_8);
                }
            } else {
                System.out.println("\n(khong co graph with-past, bo qua B)");
            }
            attnMask.close();
            er.close();
        }
    }

    static String argOr(String[] a, int i, String def) {
        if (a.length > i && !a[i].equals("-")) return a[i];
        return a.length > i ? null : def;
    }

    static OrtSession session(String path) throws Exception {
        return env.createSession(path);
    }

    static float[] readFloats(OnnxTensor t) {
        OnnxJavaType type = t.getInfo().type;
        if (type == OnnxJavaType.FLOAT16 || type == OnnxJavaType.BFLOAT16) {
            ShortBuffer sb = t.getShortBuffer().duplicate();
            float[] out = new float[sb.remaining()];
            for (int i = 0; i < out.length; i++) out[i] = halfToFloat(sb.get() & 0xFFFF);
            return out;
        }
        FloatBuffer fb = t.getFloatBuffer().duplicate();
        float[] out = new float[fb.remaining()];
        fb.get(out);
        return out;
    }

    static float halfToFloat(int h) {
        int sign = (h >>> 15) & 1;
        int exp = (h >>> 10) & 0x1F;
        int mant = h & 0x3FF;
        float v;
        if (exp == 0) v = mant * 5.9604645e-8f;
        else if (exp == 31) v = mant == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
        else v = Float.intBitsToFloat(((exp - 15 + 127) << 23) | (mant << 13));
        return sign == 1 ? -v : v;
    }

    // ---- app beam-4 replica (MoxhiBeamSearch.kt logic, translated) ----
    static class Beam { List<Integer> tokens = new ArrayList<>(); float score; }

    static float[] logSoftmax(float[] logits) {
        float max = -Float.MAX_VALUE;
        for (float v : logits) if (v > max) max = v;
        double sum = 0;
        for (float v : logits) sum += Math.exp(v - max);
        float logSum = (float) Math.log(sum);
        float[] out = new float[logits.length];
        for (int i = 0; i < logits.length; i++) out[i] = logits[i] - max - logSum;
        return out;
    }

    static List<Integer> topK(float[] values, int count) {
        List<Integer> best = new ArrayList<>();
        for (int index = 0; index < values.length; index++) {
            if (best.size() < count) best.add(index);
            else {
                int worstAt = 0;
                for (int at = 1; at < best.size(); at++)
                    if (values[best.get(at)] < values[best.get(worstAt)]) worstAt = at;
                if (values[index] > values[best.get(worstAt)]) best.set(worstAt, index);
            }
        }
        best.sort((a, b) -> Float.compare(values[b], values[a]));
        return best;
    }

    static String runBeam(OrtSession dec, OnnxTensor hiddenT, OnnxTensor attnMask) throws Exception {
        float repPenalty = 1f;
        int beamWidth = 1; // the app value for HACHIMI60
        int width = keepIds.length;
        int eosOut = -1;
        for (int i = 0; i < keepIds.length; i++) if (keepIds[i] == eosId) { eosOut = i; break; }
        List<Beam> live = new ArrayList<>();
        Beam b0 = new Beam();
        live.add(b0);
        List<Beam> finished = new ArrayList<>();
        for (int step = 0; step < 128 && !live.isEmpty() && finished.size() < beamWidth; step++) {
            List<float[]> perBeam = new ArrayList<>();
            for (Beam b : live) {
                List<Integer> prefix = new ArrayList<>();
                prefix.add(0);
                for (int col : b.tokens) prefix.add(keepIds[col]);
                long[] p = new long[prefix.size()];
                for (int i = 0; i < prefix.size(); i++) p[i] = prefix.get(i);
                OnnxTensor stepT = OnnxTensor.createTensor(env, LongBuffer.wrap(p), new long[]{1, p.length});
                Map<String, OnnxTensor> feeds = new HashMap<>();
                feeds.put("decoder_input_ids", stepT);
                feeds.put("encoder_hidden_states", hiddenT);
                feeds.put("encoder_attention_mask", attnMask);
                float[] logits;
                try (OrtSession.Result r = dec.run(feeds)) {
                    logits = readFloats((OnnxTensor) r.get(0));
                }
                stepT.close();
                int rows = Math.max(1, logits.length / width);
                perBeam.add(Arrays.copyOfRange(logits, (rows - 1) * width, rows * width));
            }
            List<Beam> candidates = new ArrayList<>();
            for (int bi = 0; bi < live.size(); bi++) {
                Beam b = live.get(bi);
                float[] row = perBeam.get(bi);
                if (repPenalty != 1f && !b.tokens.isEmpty()) {
                    for (int seen : new HashSet<>(b.tokens)) {
                        row[seen] = row[seen] > 0 ? row[seen] / repPenalty : row[seen] * repPenalty;
                    }
                }
                float[] lp = logSoftmax(row);
                for (int token : topK(lp, beamWidth)) {
                    float newScore = b.score + lp[token];
                    if (token == eosOut) {
                        Beam f = new Beam();
                        f.tokens = new ArrayList<>(b.tokens);
                        f.score = newScore;
                        finished.add(f);
                    } else {
                        Beam n = new Beam();
                        n.tokens = new ArrayList<>(b.tokens);
                        n.tokens.add(token);
                        n.score = newScore;
                        candidates.add(n);
                    }
                }
            }
            candidates.sort((x, y) -> Float.compare(y.score, x.score));
            live = candidates.size() > beamWidth ? new ArrayList<>(candidates.subList(0, beamWidth)) : candidates;
            if (beamWidth == 1 && !finished.isEmpty()) break;
        }
        List<Beam> all = new ArrayList<>(finished);
        all.addAll(live);
        Beam best = null;
        float bestScore = -Float.MAX_VALUE;
        for (Beam b : all) {
            if (b.tokens.isEmpty()) continue;
            float norm = (float) (b.score / Math.pow(Math.max(1, b.tokens.size()), ALPHA));
            if (norm > bestScore) { bestScore = norm; best = b; }
        }
        if (best == null) return "";
        List<Integer> real = new ArrayList<>();
        for (int col : best.tokens) real.add(keepIds[col]);
        return decode(real);
    }

    static String runA(OrtSession dec, OnnxTensor hiddenT, OnnxTensor attnMask) throws Exception {
        List<Integer> gen = new ArrayList<>();
        for (int step = 0; step < 128; step++) {
            List<Integer> prefix = new ArrayList<>();
            prefix.add(0);
            prefix.addAll(gen);
            long[] ids = new long[prefix.size()];
            for (int i = 0; i < prefix.size(); i++) ids[i] = prefix.get(i);
            OnnxTensor stepIds = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), new long[]{1, ids.length});
            Map<String, OnnxTensor> feeds = new HashMap<>();
            feeds.put("decoder_input_ids", stepIds);
            feeds.put("encoder_hidden_states", hiddenT);
            feeds.put("encoder_attention_mask", attnMask);
            int pick;
            try (OrtSession.Result r = dec.run(feeds)) {
                OnnxTensor logits = (OnnxTensor) r.get(0);
                float[] buf = readFloats(logits);
                long rows = Math.max(1, buf.length / keepIds.length);
                int start = (int) ((rows - 1) * keepIds.length);
                if (step < 3) top(buf, start, step);
                pick = argmax(buf, start, keepIds.length);
            }
            stepIds.close();
            int realId = keepIds[pick];
            if (realId == eosId) break;
            gen.add(realId);
        }
        return decode(gen);
    }

    static void top(float[] buf, int start, int step) {
        float[] row = Arrays.copyOfRange(buf, start, start + keepIds.length);
        Integer[] order = new Integer[row.length];
        for (int q = 0; q < order.length; q++) order[q] = q;
        Arrays.sort(order, (x, y) -> Float.compare(row[y], row[x]));
        StringBuilder sb = new StringBuilder("buoc " + step + " top3: ");
        for (int q = 0; q < 3; q++) {
            int col = order[q];
            sb.append("'").append(pieceOf(keepIds[col])).append("'(").append(String.format("%.2f", row[col])).append(") ");
        }
        System.out.println(sb);
    }

    static class NamedTensor { String name; OnnxTensor tensor; }

    static String runB(OrtSession decFirst, OrtSession decPast, OnnxTensor hiddenT,
                       OnnxTensor attnMask) throws Exception {
        List<Integer> gen = new ArrayList<>();
        List<NamedTensor> cache = new ArrayList<>();
        OnnxTensor startT = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{0L}), new long[]{1, 1});
        int pick;
        try (OrtSession.Result r = decFirst.run(Map.of(
                "decoder_input_ids", startT,
                "encoder_hidden_states", hiddenT,
                "encoder_attention_mask", attnMask))) {
            pick = argmax(readFloats((OnnxTensor) r.get(0)), 0, keepIds.length);
            int idx = 1;
            for (String name : decFirst.getOutputNames()) {
                if (idx == 1) { idx++; continue; }
                OnnxTensor t = (OnnxTensor) r.get(idx - 1);
                NamedTensor nt = new NamedTensor();
                nt.name = name.replace("present", "past_key_values");
                nt.tensor = copyTensor(t);
                System.out.println("  step1 cache " + nt.name + " " + t.getInfo().type + " " + Arrays.toString(t.getInfo().getShape()));
                cache.add(nt);
                idx++;
            }
        }
        startT.close();
        int realId = keepIds[pick];
        if (realId != eosId) gen.add(realId);

        for (int step = 1; step < 128 && realId != eosId; step++) {
            OnnxTensor lastT = OnnxTensor.createTensor(env, LongBuffer.wrap(new long[]{realId}), new long[]{1, 1});
            Map<String, OnnxTensor> feeds = new LinkedHashMap<>();
            feeds.put("decoder_input_ids", lastT);
            feeds.put("encoder_attention_mask", attnMask);
            for (NamedTensor nt : cache) feeds.put(nt.name, nt.tensor);
            OrtSession.Result r = decPast.run(feeds);
            try {
                pick = argmax(readFloats((OnnxTensor) r.get(0)), 0, keepIds.length);
                List<NamedTensor> next = new ArrayList<>();
                int idx = 1;
                for (String name : decPast.getOutputNames()) {
                    if (idx == 1) { idx++; continue; }
                    OnnxTensor t = (OnnxTensor) r.get(idx - 1);
                    NamedTensor nt = new NamedTensor();
                    nt.name = name.replace("present", "past_key_values");
                    nt.tensor = copyTensor(t);
                    next.add(nt);
                    idx++;
                }
                for (NamedTensor nt : cache) nt.tensor.close();
                cache = next;
            } finally {
                r.close();
            }
            lastT.close();
            realId = keepIds[pick];
            if (realId == eosId) break;
            gen.add(realId);
        }
        for (NamedTensor nt : cache) nt.tensor.close();
        return decode(gen);
    }

    static OnnxTensor copyTensor(OnnxTensor t) throws Exception {
        long[] shape = t.getInfo().getShape();
        if (t.getInfo().type == OnnxJavaType.FLOAT16 || t.getInfo().type == OnnxJavaType.BFLOAT16) {
            ShortBuffer sb = t.getShortBuffer().duplicate();
            short[] data = new short[sb.remaining()];
            sb.get(data);
            return OnnxTensor.createTensor(env, ShortBuffer.wrap(data), shape, t.getInfo().type);
        }
        FloatBuffer fb = t.getFloatBuffer().duplicate();
        float[] data = new float[fb.remaining()];
        fb.get(data);
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape);
    }

    static int argmax(float[] buf, int from, int len) {
        int best = 0;
        float bv = buf[from];
        for (int i = 1; i < len; i++) if (buf[from + i] > bv) { bv = buf[from + i]; best = i; }
        return best;
    }

    static String pieceOf(int id) { return idToPiece.getOrDefault(id, "?"); }

    // ---------- tokenizer (ported from MoxhiTokenizer.kt) ----------
    static void loadTokenizer(String path) throws Exception {
        JSONObject root = new JSONObject(new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)), "UTF-8"));
        JSONObject model = root.getJSONObject("model");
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
            else { String[] p = e.toString().split(" ", 2); a = p[0]; b = p[1]; }
            ranks.put(List.of(a, b), i);
        }
        byteFallback = model.optBoolean("byte_fallback", true);
        eosId = vocab.get("</s>");
        unkId = vocab.getOrDefault(model.optString("unk_token", "<unk>"), 3);
    }

    static void loadTrim(String path) throws Exception {
        JSONObject root = new JSONObject(new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)), "UTF-8"));
        JSONArray ids = root.getJSONArray("keep_ids");
        keepIds = new int[ids.length()];
        for (int i = 0; i < ids.length(); i++) keepIds[i] = ids.getInt(i);
    }

    static List<Integer> encode(String text, boolean addEos) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        List<Integer> ids = new ArrayList<>();
        for (String word : normalized.split("\\s+")) {
            if (word.isEmpty()) continue;
            for (String piece : bpe("\u2581" + word)) ids.add(vocab.getOrDefault(piece, unkId));
        }
        if (addEos) ids.add(eosId);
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
            else if (byteFallback) {
                for (byte b : ch.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    symbols.add(String.format("<0x%02X>", b & 0xFF));
            } else symbols.add("<unk>");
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
                if (piece.equals("<unk>")) { out.append('\uFFFD'); continue; }
                out.append(piece.replace("\u2581", " "));
            }
        }
        if (bytes.size() > 0) out.append(new String(bytes.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
        return out.toString().replaceFirst("^ ", "");
    }
}
