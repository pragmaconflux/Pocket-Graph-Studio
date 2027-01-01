"""Build the Studio guide from public manuals only, even in a working checkout."""
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def on_files(files, config, **kwargs):
    public = {next(iter(entry.values())) for entry in config.nav}
    media = subprocess.check_output(
        ["git", "ls-files", "-z", "--", "docs/images", "docs/samples"], cwd=ROOT
    ).decode("utf-8")
    public.update(path.removeprefix("docs/") for path in media.split("\0") if path)
    for file in list(files):
        if file.src_dir == config.docs_dir and file.src_uri not in public:
            files.remove(file)
    return files


def on_page_markdown(markdown, page, config, **kwargs):
    # Paths outside docs/ exist in the source checkout only.
    blob = config.repo_url.rstrip("/") + "/blob/main/"
    return re.sub(r"(?<=\]\()\.\./", lambda _: blob, markdown)
