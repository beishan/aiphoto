ARG AI_BASE_IMAGE=docker.m.daocloud.io/pytorch/pytorch:2.3.0-cuda12.1-cudnn8-runtime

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

# Keep release metadata after the expensive dependency layer. Changing only the
# application version must not invalidate downloaded and installed Python packages.
ARG APP_VERSION=0.26.72
ENV APP_VERSION=${APP_VERSION}
LABEL com.aiphoto.managed="true" \
      com.aiphoto.storage-migration="true" \
      org.opencontainers.image.title="aiphoto AI Service" \
      org.opencontainers.image.version="${APP_VERSION}"

COPY . .

EXPOSE 8000

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8000"]
