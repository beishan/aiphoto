ARG AI_BASE_IMAGE=docker.m.daocloud.io/pytorch/pytorch:2.3.0-cuda12.1-cudnn8-runtime

FROM docker.m.daocloud.io/nvidia/cuda:12.1.1-devel-ubuntu22.04 AS llama-builder
ARG LLAMA_CPP_VERSION=b7200
RUN apt-get update && apt-get install -y --no-install-recommends ccache cmake curl ca-certificates g++ && \
    curl -fL --retry 3 "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/${LLAMA_CPP_VERSION}" \
      -o /tmp/llama.tar.gz && mkdir /src && tar -xzf /tmp/llama.tar.gz -C /src --strip-components=1 && \
    rm -f /tmp/llama.tar.gz && rm -rf /var/lib/apt/lists/*

# Reuse completed objects even when the previous build was interrupted.
ENV CCACHE_DIR=/root/.cache/ccache CCACHE_COMPILERCHECK=content
RUN --mount=type=cache,id=aiphoto-llama-ccache,target=/root/.cache/ccache \
    cmake -S /src -B /tmp/llama-cpu -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
      -DCMAKE_C_COMPILER_LAUNCHER=ccache -DCMAKE_CXX_COMPILER_LAUNCHER=ccache \
      -DGGML_CCACHE=OFF -DGGML_NATIVE=OFF -DLLAMA_CURL=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=ON && \
    cmake --build /tmp/llama-cpu --target llama-mtmd-cli llama-server --parallel 2 && \
    install /tmp/llama-cpu/bin/llama-mtmd-cli /usr/local/bin/llama-mtmd-cpu && \
    install /tmp/llama-cpu/bin/llama-server /usr/local/bin/llama-server-cpu && \
    rm -rf /tmp/llama-cpu
RUN --mount=type=cache,id=aiphoto-llama-ccache,target=/root/.cache/ccache \
    cmake -S /src -B /tmp/llama-cuda -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
      -DCMAKE_C_COMPILER_LAUNCHER=ccache -DCMAKE_CXX_COMPILER_LAUNCHER=ccache \
      -DCMAKE_CUDA_COMPILER_LAUNCHER=ccache \
      -DGGML_CCACHE=OFF -DGGML_NATIVE=OFF -DLLAMA_CURL=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=ON \
      -DGGML_CUDA=ON -DCMAKE_CUDA_ARCHITECTURES="75;80;86;89" && \
    cmake --build /tmp/llama-cuda --target llama-mtmd-cli llama-server --parallel 2 && \
    install /tmp/llama-cuda/bin/llama-mtmd-cli /usr/local/bin/llama-mtmd-cuda && \
    install /tmp/llama-cuda/bin/llama-server /usr/local/bin/llama-server-cuda && \
    rm -rf /tmp/llama-cuda && ccache --show-stats

FROM ${AI_BASE_IMAGE}

WORKDIR /app

# Use Chinese mirrors
RUN sed -i 's|http://archive.ubuntu.com|https://mirrors.aliyun.com|g' /etc/apt/sources.list && \
    sed -i 's|http://security.ubuntu.com|https://mirrors.aliyun.com|g' /etc/apt/sources.list

# Install system dependencies
RUN apt-get update && apt-get install -y \
    libgl1-mesa-glx \
    libglib2.0-0 \
    build-essential \
    wget unzip ffmpeg tesseract-ocr \
    && rm -rf /var/lib/apt/lists/*

# Models are never baked into the image or downloaded at startup.
RUN mkdir -p /models

COPY requirements.txt .
# The upstream CUDA 12 build of ORT 1.18.0 uses cuDNN 8.
RUN --mount=type=cache,id=aiphoto-ai-pip,target=/root/.cache/pip,sharing=locked \
    pip download --index-url https://aiinfra.pkgs.visualstudio.com/PublicPackages/_packaging/onnxruntime-cuda-12/pypi/simple/ \
    --only-binary=:all: --no-deps --dest /tmp/ort-wheel onnxruntime-gpu==1.18.0 && \
    pip install -i https://mirrors.aliyun.com/pypi/simple/ \
    --trusted-host mirrors.aliyun.com -r requirements.txt /tmp/ort-wheel/*.whl && \
    rm -f /tmp/ort-wheel/*.whl

COPY --from=llama-builder /usr/local/bin/llama-mtmd-cpu /usr/local/bin/llama-mtmd-cuda /usr/local/bin/llama-server-cpu /usr/local/bin/llama-server-cuda /usr/local/bin/
COPY --from=llama-builder /src/LICENSE /usr/share/doc/llama.cpp/LICENSE
COPY --from=llama-builder /usr/local/cuda/targets/x86_64-linux/lib/libcudart.so.12* /usr/local/lib/
COPY --from=llama-builder /usr/local/cuda/targets/x86_64-linux/lib/libcublas.so.12* /usr/local/lib/
COPY --from=llama-builder /usr/local/cuda/targets/x86_64-linux/lib/libcublasLt.so.12* /usr/local/lib/
RUN ldconfig && llama-mtmd-cpu --help >/dev/null && \
    ldd /usr/local/bin/llama-mtmd-cuda > /tmp/llama-cuda-ldd && \
    cat /tmp/llama-cuda-ldd && \
    ! grep 'not found' /tmp/llama-cuda-ldd | grep -v '^[[:space:]]*libcuda\.so\.1 => not found$' && \
    rm /tmp/llama-cuda-ldd

# Keep release metadata after the expensive dependency layer. Changing only the
# application version must not invalidate downloaded and installed Python packages.
ARG APP_VERSION=0.26.128
ENV APP_VERSION=${APP_VERSION}
LABEL com.aiphoto.managed="true" \
      com.aiphoto.storage-migration="true" \
      org.opencontainers.image.title="aiphoto AI Service" \
      org.opencontainers.image.version="${APP_VERSION}"

COPY . .

EXPOSE 8000

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000"]
