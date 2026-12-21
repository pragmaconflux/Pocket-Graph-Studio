import com.abrah.nightmare.*;
import java.util.*;
import java.util.zip.ZipFile;

// Host checks against compiled app code and the APK. No Android hardware is emulated.
class CheckRuntime {
    static void check(boolean ok, String problem) {
        if (!ok) throw new AssertionError(problem);
    }

    public static void main(String[] args) throws Exception {
        var runtime = PocketRuntime.INSTANCE;
        var table = DeviceProbe.class.getDeclaredField("SOC_TO_ARCH");
        table.setAccessible(true);
        var chips = (Map<?, ?>) table.get(null);
        var cases = Map.of("SM8650",75, "SM8650-AC",75, "sm8650P",75,
                "SM8850",81, " SM8850-AC ",81, "SM8850P",81, "SM8850 for Galaxy",81);
        for (var entry : cases.entrySet()) {
            var part = runtime.normalizeSoc(entry.getKey());
            check(entry.getValue().equals(chips.get(part)), entry.getKey());
        }
        check(!runtime.getArches().contains(79), "S25 runtime not staged");
        try {
            runtime.libraries(79);
            throw new AssertionError("Unsupported runtime selected");
        } catch (IllegalArgumentException expected) {}
        try (var apk = new ZipFile(args[0])) {
            for (int arch : List.of(75, 81)) {
                var stem = "libQnnHtpV" + arch;
                var libs = runtime.libraries(arch);
                check(libs.size() == 5 && new HashSet<>(libs).equals(Set.of("libQnnHtp.so", "libQnnSystem.so",
                        stem+".so", stem+"Skel.so", stem+"Stub.so")), "Wrong QNN libraries");
                for (var name : libs) check(apk.getEntry("assets/pocket-runtime/"+name) != null, name);
                var skel = runtime.skel(arch);
                check(skel.equals("libggml-htp-v"+arch+".so") && apk.getEntry("assets/ditlibs/"+skel) != null, skel);
                var device = new DitMemoryPlan.Device(arch, true, (arch == 75 ? 12L : 16L) << 30, 9L << 30);
                var req = new DitMemoryPlan.Request(null, Family.MOSS, 512, 512, 0, null, 0L, false, false, false);
                for (var cap : Arrays.asList(null, "2.25", "4.0")) {
                    var plan = DitMemoryPlan.INSTANCE.plan(req, device, cap, null);
                    check(("2.25".equals(cap) ? "2.25" : "2.75").equals(plan.getBudget()), plan.toString());
                    check(plan.getAllDisk() && !plan.getKeepDit(), plan.toString());
                }
                System.out.println("v"+arch+" passed chip mapping, APK selection, MOSS streaming and budget checks.");
            }
        }
    }
}
