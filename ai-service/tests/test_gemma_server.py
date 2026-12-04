"""Test the local Gemma process and image protocol without model weights."""

import importlib.util
import io
import json
from pathlib import Path
import subprocess
import unittest
from unittest.mock import Mock, patch


class GemmaServerTest(unittest.TestCase):
    def setUp(self):
        path = Path(__file__).resolve().parents[1] / "models" / "gemma_caption.py"
        spec = importlib.util.spec_from_file_location("gemma_server_test", path)
        self.server_module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.server_module)

    def test_one_process_serves_multiple_images_and_is_released(self):
        process = Mock()
        process.poll.return_value = None
        process.stderr = io.BytesIO(b"load_tensors: offloaded 35/35 layers to GPU\n")
        requests = []

        def open_url(request, timeout):
            if isinstance(request, str):
                response = io.BytesIO()
                response.status = 200
                return response
            requests.append(json.loads(request.data))
            return io.BytesIO(b'{"choices":[{"message":{"content":"caption"}}]}')

        image = Mock()
        image.save.side_effect = lambda buffer, **kwargs: buffer.write(b"jpeg")
        with patch.object(self.server_module.socket, "socket") as socket:
            socket.return_value.__enter__.return_value.getsockname.return_value = ("127.0.0.1", 43123)
            with patch.object(subprocess, "Popen", return_value=process) as spawn:
                with patch.object(self.server_module, "open_local", side_effect=open_url):
                    server = self.server_module.GemmaCaptionServer(["llama-server-cuda", "-ngl", "999"], True)
                    try:
                        self.assertEqual(server.describe(image, "first", 100), "caption")
                        self.assertEqual(server.describe(image, "second", 200), "caption")
                    finally:
                        server.close()

        spawn.assert_called_once()
        process.terminate.assert_called_once()
        self.assertEqual([item["max_tokens"] for item in requests], [100, 200])
        self.assertEqual(requests[1]["messages"][0]["content"][1]["text"], "second")
        self.assertEqual(requests[0]["messages"][0]["content"][0]["image_url"]["url"],
                         "data:image/jpeg;base64,anBlZw==")

    def test_refuses_partial_cuda_offload_and_stops_process(self):
        process = Mock()
        process.poll.return_value = None
        process.stderr = io.BytesIO(b"load_tensors: offloaded 20/35 layers to GPU\n")
        response = io.BytesIO()
        response.status = 200
        with patch.object(self.server_module.socket, "socket") as socket:
            socket.return_value.__enter__.return_value.getsockname.return_value = ("127.0.0.1", 43123)
            with patch.object(subprocess, "Popen", return_value=process):
                with patch.object(self.server_module, "open_local", return_value=response):
                    with patch.object(self.server_module, "Event") as event:
                        event.return_value.wait.return_value = False
                        with self.assertRaisesRegex(RuntimeError, "全部语言层"):
                            self.server_module.GemmaCaptionServer(["llama-server-cuda"], True)
        process.terminate.assert_called_once()
