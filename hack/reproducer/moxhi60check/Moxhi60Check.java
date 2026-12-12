// Manual check for the fork's MoxhiMT-60 ONNX swap (MY_CHANGES.md).
// Verifies the int8 export's graph inputs/outputs and tokenizer.json shape
// match what app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/ expects.
//
// Run (JDK 17+, jars + model files in a folder):
//   java --class-path "onnxruntime.jar;json.jar" Moxhi60Check.java <dir>
//
// Not a Gradle test: it needs ~85 MB of model files from Hugging Face.
import ai.onnxruntime.*;
import java.io.File;
import java.nio.file.*;
import org.json.*;

public class Moxhi60Check {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args.length > 0 ? args[0] : ".");
        tokenizer(dir.resolve("60_tokenizer.json"), "MoxhiMT-60 build");
        tokenizer(dir.resolve("30_tokenizer.json"), "MoxhiMT-30-onnx (current app set)");
        tokenizer(dir.resolve("hach_tokenizer.json"), "HachimiMT-30-onnx (DanVP export)");
        graph(dir.resolve("encoder60.onnx"), "encoder");
        graph(dir.resolve("decoder60.onnx"), "decoder");
        graph(dir.resolve("encoder_hach.onnx"), "hachimi30 encoder");
        graph(dir.resolve("decoder_hach.onnx"), "hachimi30 decoder");
        graph(dir.resolve("encoder_hach60.onnx"), "hachimi60-q8 encoder");
        graph(dir.resolve("decoder_hach60.onnx"), "hachimi60-q8 decoder");
    }

    static void tokenizer(Path file, String label) throws Exception {
        if (!Files.isRegularFile(file)) { System.out.println("SKIP tokenizer " + label); return; }
        JSONObject model = new JSONObject(Files.readString(file)).getJSONObject("model");
        JSONObject vocab = model.getJSONObject("vocab");
        JSONArray merges = model.getJSONArray("merges");
        System.out.println("== tokenizer: " + label + " ==");
        System.out.println("  type=" + model.optString("type")
            + " vocab=" + vocab.length() + " merges=" + merges.length()
            + " byte_fallback=" + model.optString("byte_fallback", "(absent, code defaults true)")
            + " unk=" + model.optString("unk_token", "(absent)"));
        System.out.println("  </s> id=" + vocab.opt("</s>") + " <pad> id=" + vocab.opt("<pad>")
            + " <unk> id=" + vocab.opt("<unk>") + " <0xE7> present=" + vocab.has("<0xE7>"));
        System.out.println("  merge[0]=" + merges.get(0) + " merge[last]=" + merges.get(merges.length() - 1));
    }

    static void graph(Path file, String label) throws Exception {
        if (!Files.isRegularFile(file)) { System.out.println("SKIP graph " + label); return; }
        try (OrtEnvironment env = OrtEnvironment.getEnvironment();
             OrtSession session = env.createSession(file.toString())) {
            System.out.println("== graph: " + label + " ==");
            for (String name : session.getInputNames()) {
                TensorInfo info = (TensorInfo) session.getInputInfo().get(name).getInfo();
                System.out.println("  in  " + name + " " + info.type + " " + java.util.Arrays.toString(info.getShape()));
            }
            for (String name : session.getOutputNames()) {
                var info = session.getOutputInfo().get(name).getInfo();
                if (info instanceof ai.onnxruntime.TensorInfo t) {
                    System.out.println("  out " + name + " " + t.type + " " + java.util.Arrays.toString(t.getShape()));
                } else {
                    System.out.println("  out " + name);
                }
            }
        }
    }
}
