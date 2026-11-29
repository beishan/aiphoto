"""Offline translation for photo captions."""

import torch
from transformers import MarianMTModel, MarianTokenizer


class TranslationModel:
    def __init__(self, path: str, device: str):
        self.device = device
        self.tokenizer = MarianTokenizer.from_pretrained(path, local_files_only=True)
        self.model = MarianMTModel.from_pretrained(path, local_files_only=True).to(device).eval()

    @torch.inference_mode()
    def translate(self, text: str) -> str:
        inputs = self.tokenizer(text, return_tensors="pt", truncation=True, max_length=512)
        output = self.model.generate(**inputs.to(self.device), max_new_tokens=200)
        return self.tokenizer.decode(output[0], skip_special_tokens=True).strip()
