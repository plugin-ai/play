"""Materialize pinned Android speech build inputs. No device network access is required."""
import hashlib
import os
from pathlib import Path
import shutil
import sys
import tempfile
import urllib.request

MODEL = "https://huggingface.co/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e/"
FILES = {
    "preprocess.onnx": "f33addce61a143460fe753b5ee5b7db255e5140b5b779c065b94f6c83ff0bf4e",
    "encode.int8.onnx": "8774dfba578de027ec6595c2c654a0836434489bc963a0db124a7f181f571acb",
    "uncached_decode.int8.onnx": "216737000dd5881a17aa043f6bbd286add33e4c3b0ae257153e2ec15438bdc41",
    "cached_decode.int8.onnx": "2aff28bba6a03d8dcf5c9feac45462629bae37317442299f28115ad09da773f6",
    "tokens.txt": "1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea",
    "LICENSE": "29f60769d1779eb7e196d96b8d2dd471d0263cf8200c79e55c0c00183971ee1b",
}
RUNTIME = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.12.30/sherpa-onnx-static-link-onnxruntime-1.12.30.aar"

def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()

def fetch(url, dest, expected):
    if dest.is_file() and digest(dest) == expected:
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=dest.parent, delete=False) as out:
        temp = Path(out.name)
        try:
            with urllib.request.urlopen(url, timeout=90) as response:
                shutil.copyfileobj(response, out)
            out.flush()
            if digest(temp) != expected:
                raise ValueError("Checksum mismatch for " + dest.name)
            os.replace(temp, dest)
        finally:
            temp.unlink(missing_ok=True)

if __name__ == "__main__":
    root = Path(sys.argv[1])
    fetch(RUNTIME, root / "sherpa.aar", "6db012a1f62eb401371253f75366f8ffe8b906b6e11d18ce3f90b8415dcc3fa5")
    for name, checksum in FILES.items():
        fetch(MODEL + name, root / "assets" / "moonshine-en" / name, checksum)
