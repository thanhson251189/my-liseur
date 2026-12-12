// Quick vocab probe: does the tokenizer.json vocab actually contain the Chinese pieces?
import java.nio.file.*;
import org.json.*;

public class VocabProbe {
    public static void main(String[] args) throws Exception {
        String path = args[0];
        JSONObject model = new JSONObject(new String(Files.readAllBytes(Path.of(path)), "UTF-8")).getJSONObject("model");
        JSONObject v = model.getJSONObject("vocab");
        System.out.println("vocab size = " + v.length());
        String[] probes = {"他", "\u2581他", "抬", "\u2581抬", "剑", "\u2581剑", "Hắn", "\u2581H\u1eafn", "<0xE4>"};
        for (String p : probes) {
            System.out.println("  '" + p + "' -> " + (v.has(p) ? v.getInt(p) : "MISSING"));
        }
        int cjk = 0;
        for (String k : v.keySet()) {
            for (int i = 0; i < k.length(); ) {
                int cp = k.codePointAt(i);
                i += Character.charCount(cp);
                if (cp >= 0x4E00 && cp <= 0x9FFF) { cjk++; break; }
            }
        }
        System.out.println("keys chua CJK: " + cjk);
    }
}
