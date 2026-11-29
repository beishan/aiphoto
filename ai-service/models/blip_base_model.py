"""Lightweight local BLIP image captioning."""

import torch
from transformers import BlipForConditionalGeneration, BlipProcessor

from media import decode_media


class BLIPBaseModel:
    def __init__(self, path: str, device: str):
        self.device = device
        self.dtype = torch.float16 if device == "cuda" else torch.float32
        self.processor = BlipProcessor.from_pretrained(path, local_files_only=True, use_fast=False)
        self.model = BlipForConditionalGeneration.from_pretrained(
            path, local_files_only=True, use_safetensors=True, torch_dtype=self.dtype,
        ).to(device).eval()

    @torch.inference_mode()
    def generate_caption(self, data: bytes, filename: str) -> str:
        image = decode_media(data, filename)
        inputs = self.processor(images=image, return_tensors="pt").to(self.device, self.dtype)
        output = self.model.generate(**inputs, max_new_tokens=48, num_beams=3)
        return self.processor.decode(output[0], skip_special_tokens=True).strip()
