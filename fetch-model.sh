#!/bin/sh
set -eu

revision=ea104dacec62c0de699686887e3f920caeb4f3e3
source="https://huggingface.co/Xenova/bge-small-en-v1.5/resolve/$revision"
target="$(dirname "$0")/models/bge-small-en-v1.5"

mkdir -p "$target"
cd "$target"

curl -fsSL --retry 3 -o model_quantized.onnx "$source/onnx/model_quantized.onnx"
curl -fsSL --retry 3 -o tokenizer.json "$source/tokenizer.json"

shasum -a 256 -c <<'CHECKSUMS'
6c9c6101a956d62dfb5e7190c538226c0c5bb9cb27b651234b6df063ee7dbfe4  model_quantized.onnx
d241a60d5e8f04cc1b2b3e9ef7a4921b27bf526d9f6050ab90f9267a1f9e5c66  tokenizer.json
CHECKSUMS
