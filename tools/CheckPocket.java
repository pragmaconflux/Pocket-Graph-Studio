import com.abrah.nightmare.PocketComfy;
import org.json.*;
import java.nio.file.*;

// Run against the compiled Android app classes on the host. No device or weights required.
class CheckPocket {
    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) throws Exception {
        var bridge = PocketComfy.INSTANCE;
        var official = bridge.read(Files.readString(Path.of(args[0])));
        check(official.getPrompt().startsWith("Cinematic night street photograph"));
        check(official.getWidth() == 1024 && official.getHeight() == 1024);
        check(official.getSeed() > 0);
        var small = new PocketComfy.Plan("A red fox below snow-covered pines at dawn, soft light, photograph", 512, 512, 42);
        for (var p : new PocketComfy.Plan[]{official, small, new PocketComfy.Plan("🌿\n\"quote\"", 640, 896, 0)}) {
            var json = bridge.write(p);
            check(bridge.read(json).equals(p));
            var root = new JSONObject(json);
            var nodes = root.getJSONArray("nodes");
            var wires = root.getJSONArray("links");
            check(nodes.length() == 10 && wires.length() == 10);
            for (int i = 0; i < wires.length(); i++) {
                var l = wires.getJSONArray(i);
                var output = nodes.getJSONObject(l.getInt(1)-1).getJSONArray("outputs").getJSONObject(l.getInt(2));
                var input = nodes.getJSONObject(l.getInt(3)-1).getJSONArray("inputs").getJSONObject(l.getInt(4));
                check(input.getInt("link") == l.getInt(0));
                check(output.getJSONArray("links").toList().contains(l.getInt(0)));
                check(input.getString("type").equals(l.getString(5)) && output.getString("type").equals(l.getString(5)));
            }
        }
        for (String invalid : new String[]{"{}", bridge.write(small).replace("moss_image_sft", "sdxl"), "{broken"}) {
            try { bridge.read(invalid); throw new AssertionError(); }
            catch (RuntimeException expected) {}
        }
        var api = """
            {"3":{"class_type":"KSampler","inputs":{"model":["1",0],"positive":["2",0],"latent_image":["4",0],"seed":42}},
             "1":{"class_type":"UNETLoader","inputs":{"unet_name":"moss_image_sft_int8_convrot.safetensors"}},
             "2":{"class_type":"CLIPTextEncode","inputs":{"text":"a fox"}},
             "4":{"class_type":"EmptyFlux2LatentImage","inputs":{"width":256,"height":4096}}}
            """;
        check(bridge.read(api).equals(new PocketComfy.Plan("a fox",512,2048,42)));
        Files.writeString(Path.of(args[1]), bridge.write(small));
        System.out.println("Passed template, API, size limits, invalid input, socket consistency, Unicode and round-trip checks.");
    }
}
