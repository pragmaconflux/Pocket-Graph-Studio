# Studio documentation

[Read the current guide](../docs/index.md) · [Build Studio](../docs/BUILDING.md) · [Experimental video data](../docs/STREAMCORE.md#s26-ultra-measurements)

The Markdown files under `docs/` supply both GitHub and the optional MkDocs site. `hooks.py` limits the site to public pages and tracked samples. Run these commands from the repository root in a Python environment with Git available.

```sh
python -m pip install "mkdocs>=1.6,<2" "mkdocs-material>=9.5,<10"
python -m mkdocs build --strict -f guide/mkdocs.yml
python guide/check.py
```

Open `build/studio-guide/index.html` to review the output. The guide workflow checks documentation changes. Deployment is a separate manual action and requires GitHub Pages to be configured.

## Upstream archive

[Original user guide](upstream/index.md) · [Original build instructions](upstream/BUILDING.md) · [Credits](upstream/credits.md)

The archive documents Nightmare Mobile, including its own screenshots, app downloads and features. It is excluded from the Studio site.