"""Check repository links, generated pages and downloadable timing tables offline."""
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit
import csv
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
SITE = ROOT / "build/studio-guide"


class Page(HTMLParser):
    def __init__(self, path):
        super().__init__()
        self.links, self.ids = [], set()
        self.feed(path.read_text(encoding="utf-8"))

    def handle_starttag(self, tag, attrs):
        for key, value in attrs:
            if value and key in ("src", "href"):
                self.links.append(value)
            if value and key == "id":
                self.ids.add(value)


def verify_site():
    pages = {p.name: Page(p) for p in SITE.glob("*.html") if p.name != "404.html"}
    assert "index.html" in pages and "GUIDE.html" in pages, "Build the guide first"
    for name, page in pages.items():
        for link in page.links:
            ref = urlsplit(link)
            if ref.scheme or ref.netloc:
                continue
            target = unquote(ref.path) or name
            if target in (".", "./"):
                target = "index.html"
            assert (SITE / target).is_file(), (name, link)
            if ref.fragment and target in pages:
                assert unquote(ref.fragment) in pages[target].ids, (name, link)
    return pages


def verify_repo(pages):
    tracked = set(subprocess.check_output(
        ["git", "ls-files", "-z"], cwd=ROOT
    ).decode("utf-8").split("\0"))
    texts = ["README.md", "guide/README.md", "tools/subtraction/README.md"]
    texts += ["docs/" + Path(name).stem + ".md" for name in pages]
    for name in texts:
        assert name in tracked, name
        path = ROOT / name
        content = path.read_text(encoding="utf-8")
        for link in re.findall(r'(?:\]\(|(?:src|href)=")([^"\s)]+)', content):
            ref = urlsplit(link)
            if ref.scheme or ref.netloc:
                continue
            target = (path.parent / unquote(ref.path)).resolve() if ref.path else path
            rel = target.relative_to(ROOT).as_posix()
            assert rel in tracked, (name, link)
            if ref.fragment and rel == "README.md":
                home = target.read_text(encoding="utf-8")
                anchors = {re.sub(r"[^\w -]", "", title.lower()).replace(" ", "-")
                           for title in re.findall(r"^#+ (.+)$", home, re.M)}
                anchors.update(re.findall(r'<a id="([^"]+)">', home))
                assert ref.fragment in anchors, (name, link)
    print(f"Checked {len(texts)} manuals and {len(pages)} rendered pages")


def verify_data():
    def rows(name):
        with (ROOT / "docs/samples" / name).open(encoding="utf-8-sig", newline="") as stream:
            return list(csv.DictReader(stream))

    for row in rows("moss-s26.csv"):
        assert sum(int(row[k + "_ms"]) for k in ("first", "second", "third")) == int(row["queue_ms"])
    for row in rows("streamcore-fast.csv"):
        assert int(row["frames"]) == 240 and row["audio_ms"] == row["video_ms"] == "10000"
        assert (int(row["wall_ms"]) <= 900000) == (row["ten_second_wall_goal"] == "within")
    for row in rows("resize-s26.csv"):
        if row["resize_status"] == "passed":
            assert 0 < int(row["resize_encode_ms"]) <= int(row["resize_ms"])
            assert row["output_audio_matches_input"] == "yes"
        else:
            assert not row["resize_ms"], "A failed edit cannot count as a completed resize"
    print("Verified image, video and resize tables")


if __name__ == "__main__":
    verify_repo(verify_site())
    verify_data()