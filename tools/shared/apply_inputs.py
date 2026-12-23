"""Use the explicit shared reader for GGUF and safetensors metadata parsers."""
from pathlib import Path
import sys
import shutil
io = Path(sys.argv[1]) / "3rdparty/stable-diffusion.cpp/src/model_io"
pending = {}
for name, count in [("gguf_io.cpp",1), ("gguf_reader_ext.h",6), ("safetensors_io.cpp",2)]:
    path=io/name
    text=path.read_text(encoding="utf8")
    if '#include "model_input.hpp"' in text:
        if text.count("pg::Input")!=count: raise ValueError(name)
        continue
    update=text.replace("std::ifstream file(file_path, std::ios::binary)", "pg::Input file(file_path, std::ios::binary)")
    update=update.replace("std::ifstream& file,", "std::istream& file,")
    if name=="gguf_reader_ext.h":
        update=update.replace("std::ifstream", "pg::Input")
    expected=count
    if update.count("pg::Input")!=expected: raise ValueError(name)
    pending[path]='#include "model_input.hpp"\n'+update
shutil.copyfile(Path(__file__).with_name("model_input.hpp"),io/"model_input.hpp")
for path,update in pending.items():
    path.write_text(update,encoding="utf8",newline="\n")
