#!/bin/bash
# Run on the LLM machine to serve Qwen4-35B-A3B with llama.cpp instead of Ollama (12 GB GPU + 32 GB RAM):
# attention on the GPU, the experts of the first layers on the CPU, the 20B n-gram table read from disk on demand,
# the built-in draft module on. One slot and a 24k context, the settings the translations were judged with.
#   bash setup-llamacpp-remote.sh <bind-ip>      # your Tailscale IP, so it is reachable only inside your tailnet
# Then on the transcription machine set LLM_BACKEND=llamacpp, OLLAMA_URL=http://<bind-ip>:8090 and LLM_MODEL=qwen4-35b-a3b
# in ~/.config/audio-notes/env and restart audio-notes. Going back: restore those three lines, restart, and here
# `sudo systemctl disable --now llama-server` (Ollama stays installed and untouched).
set -e
BIND=${1:?usage: setup-llamacpp-remote.sh <bind-ip>}
B=${LLAMA_BUILD:-b13002}; Q=${QUANT:-UD-Q4_K_M}; D=$HOME/llm
mkdir -p $D/bin $D/models; cd $D
sudo apt-get install -y -q libgomp1
for f in llama-$B-bin-ubuntu-cuda-12.8-x64.tar.gz cudart-llama-$B-bin-ubuntu-cuda-12.8-x64.tar.gz; do
  [ -d bin/${f%.tar.gz} ] || { curl -fL -C - -o $f https://github.com/ggml-org/llama.cpp/releases/download/$B/$f; tar xzf $f -C bin; }
done
for n in 1 2; do f=Qwen4-35B-A3B-$Q-0000$n-of-00002.gguf; curl -fL -C - --retry 20 -o models/$f https://huggingface.co/unsloth/Qwen4-35B-A3B-GGUF/resolve/main/$Q/$f; done
sudo tee /etc/systemd/system/llama-server.service >/dev/null <<UNIT
[Unit]
Description=llama-server (Turnwise LLM)
After=network-online.target tailscaled.service
[Service]
User=$USER
WorkingDirectory=$D/bin/llama-$B
Environment=LD_LIBRARY_PATH=$D/bin/llama-$B:$D/bin/cudart-llama-$B-bin-ubuntu-cuda-12.8-x64
ExecStart=$D/bin/llama-$B/llama-server -m $D/models/Qwen4-35B-A3B-$Q-00001-of-00002.gguf --alias qwen4-35b-a3b -ngl 99 --n-cpu-moe 30 -c 24576 -np 1 -ctk q8_0 -ctv q8_0 -fa on --jinja --load-mode mmap --lazy-mode on --spec-type draft-mtp --spec-draft-n-max 1 -t 6 --host $BIND --port 8090 --no-webui
Restart=always
RestartSec=5
[Install]
WantedBy=default.target
UNIT
sudo systemctl daemon-reload
sudo systemctl enable --now llama-server
echo "waiting for the model to load..."; until curl -sf http://$BIND:8090/health >/dev/null; do sleep 3; done; echo ready
