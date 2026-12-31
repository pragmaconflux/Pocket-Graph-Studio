"""Validate Gradle XML coverage without relying on cached console output."""
import os
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
BASE = "com.abrah.nightmare."
CORE = {BASE + name + "Test" for name in (
    "StreamCancellation StreamCompletion StreamContinuity StreamCopy StreamDocumentIdentity StreamDocuments "
    "StreamDraft StreamExport StreamLatents StreamLiveFrame StreamMotion StreamPanel "
    "StreamPartWait StreamPicture StreamPreviews StreamProgress StreamScale WanStream MossQueueText "
    "npu.StreamCheckpoint npu.StreamJoinMix npu.StreamPcm npu.StreamVideoWriter npu.WanParts npu.FrameInterp "
    "npu.H3Node npu.MotionTrack PocketVideoPolicy"
).split()}


WINDOWS_LINK_TESTS = {
    BASE + "StreamPreviewsTest.skipsSymlinks",
    BASE + "SharedFilesTest.theLaunchFolderLinksEveryPart",
}


def verify(suites, required=CORE, windows=os.name == "nt"):
    seen = set()
    passed = skipped = 0
    for root in suites:
        name = root.attrib["name"]
        if root.tag != "testsuite" or name in seen:
            raise ValueError("Invalid or repeated suite " + name)
        seen.add(name)
        cases = root.findall("testcase")
        if not cases or len(cases) != int(root.attrib["tests"]):
            raise ValueError("Incomplete suite " + name)
        if int(root.attrib["failures"]) or int(root.attrib["errors"]):
            raise ValueError("Failed suite " + name)
        ignored = 0
        for item in cases:
            case = name + "." + item.attrib["name"]
            if item.find("failure") is not None or item.find("error") is not None:
                raise ValueError("Failed test " + case)
            if item.find("skipped") is not None:
                if not windows or case not in WINDOWS_LINK_TESTS:
                    raise ValueError("Unexpected skip " + case)
                ignored += 1
        if ignored != int(root.attrib["skipped"]):
            raise ValueError("Wrong skip count " + name)
        passed += len(cases) - ignored
        skipped += ignored
    if required - seen:
        raise ValueError("Missing suites " + ", ".join(sorted(required - seen)))
    return len(seen), passed, skipped


if __name__ == "__main__":
    folder = ROOT / "app/build/test-results/testDebugUnitTest"
    count, passed, skipped = verify(ET.parse(xml).getroot() for xml in folder.glob("TEST-*.xml"))
    print(f"{count} suites, {passed} passed, {skipped} skipped, no failures")
