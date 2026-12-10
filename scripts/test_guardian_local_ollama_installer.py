from pathlib import Path
import unittest


REPO_ROOT = Path(__file__).resolve().parents[1]
INSTALLER = REPO_ROOT / "scripts" / "Install-GuardianLocalOllamaRunner.ps1"
WORKER = REPO_ROOT / "scripts" / "guardian_multiflow.py"


class GuardianLocalOllamaInstallerContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.installer = INSTALLER.read_text(encoding="utf-8")
        cls.worker = WORKER.read_text(encoding="utf-8")

    def test_installer_does_not_require_unused_aider(self):
        self.assertNotIn("Get-Command aider", self.installer)
        self.assertNotIn("aider --version", self.installer)
        self.assertNotIn(" -m aider ", self.installer)

    def test_installer_checks_the_configured_ollama_model(self):
        self.assertIn("Test-OllamaModel -Model $OllamaModel", self.installer)
        self.assertIn("http://127.0.0.1:11434/api/tags", self.installer)

    def test_worker_uses_local_ollama_http_api(self):
        self.assertIn('DEFAULT_OLLAMA_URL = "http://127.0.0.1:11434"', self.worker)
        self.assertIn('base_url + "/api/chat"', self.worker)
        self.assertIn("validate_local_ollama_url", self.worker)

    def test_installer_preserves_local_only_runner_labels(self):
        self.assertIn("'--labels','guardian-windows,ollama'", self.installer)
        self.assertIn("Register-ScheduledTask", self.installer)


if __name__ == "__main__":
    unittest.main()
