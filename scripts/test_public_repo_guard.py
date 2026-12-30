import unittest
import pathlib

from public_repo_guard import current_tree_secret_labels, trusted_admin_delivery_workflow


class TelegramTokenGuardTest(unittest.TestCase):
    def token(self, suffix="x"):
        # Construct a synthetic fixture; never commit a complete credential.
        return "123456789" + ":" + "x" * 34 + suffix

    def test_catches_tokens_ending_in_each_valid_character_class(self):
        for last in ["x", "7", "_", "-"]:
            self.assertIn("Telegram bot token", current_tree_secret_labels('token="' + self.token(last) + '"'))

    def test_catches_bot_api_urls_and_whitespace_delimiters(self):
        self.assertIn("Telegram bot token", current_tree_secret_labels("https://api.telegram.org/bot" + self.token("-") + "/sendDocument"))
        self.assertIn("Telegram bot token", current_tree_secret_labels(" " + self.token("-") + " "))

    def test_does_not_accept_wrong_lengths_or_secret_expressions(self):
        self.assertEqual([], current_tree_secret_labels(self.token() + "x"))
        self.assertEqual([], current_tree_secret_labels(self.token()[:-1]))
        self.assertEqual([], current_tree_secret_labels("${{ secrets.TELEGRAM_BOT_TOKEN }}"))


class AdminDeliveryWorkflowGuardTest(unittest.TestCase):
    """The delivery workflow holds the same narrow exception the job it replaced held."""

    PATH = pathlib.Path(__file__).resolve().parent.parent / ".github/workflows/admin-delivery.yml"

    def text(self):
        return self.PATH.read_text(encoding="utf-8")

    def trusted(self, text):
        return trusted_admin_delivery_workflow(".github/workflows/admin-delivery.yml", text)

    def test_the_delivery_workflow_as_committed_is_trusted(self):
        self.assertTrue(self.trusted(self.text()))

    def test_no_other_file_is_trusted(self):
        self.assertFalse(trusted_admin_delivery_workflow(".github/workflows/android-ci.yml", self.text()))

    def test_a_second_secret_is_refused(self):
        text = self.text().replace(
            "TELEGRAM_CHAT_ID: ${{ secrets.TELEGRAM_CHAT_ID }}",
            "TELEGRAM_CHAT_ID: ${{ secrets.TELEGRAM_CHAT_ID }}\n          EXTRA: ${{ secrets.SOMETHING_ELSE }}",
            1,
        )
        self.assertFalse(self.trusted(text))

    def test_a_second_trigger_is_refused(self):
        text = self.text().replace("on:\n  workflow_run:", "on:\n  push:\n  workflow_run:", 1)
        self.assertFalse(self.trusted(text))

    def test_a_changed_branch_filter_is_refused(self):
        text = self.text().replace("    branches: [main]", "    branches: [main, feat/x]", 1)
        self.assertFalse(self.trusted(text))

    def test_a_changed_environment_is_refused(self):
        text = self.text().replace("    environment: copilot", "    environment: production", 1)
        self.assertFalse(self.trusted(text))

    def test_a_secret_in_a_workflow_level_env_is_refused(self):
        text = self.text().replace(
            "env:\n  JAVA_VERSION:",
            "env:\n  LEAKED: ${{ secrets.TELEGRAM_BOT_TOKEN }}\n  JAVA_VERSION:",
            1,
        )
        self.assertFalse(self.trusted(text))

    def test_a_second_job_that_uses_a_secret_is_refused(self):
        text = self.text() + "\n  sneak:\n    runs-on: ubuntu-24.04\n    steps:\n      - run: echo ${{ secrets.TELEGRAM_CHAT_ID }}\n"
        self.assertFalse(self.trusted(text))

    def test_a_weakened_condition_is_refused(self):
        text = self.text().replace(
            "    if: ${{ github.event.workflow_run.head_branch == 'main' }}",
            "    if: ${{ true }}",
            1,
        )
        self.assertFalse(self.trusted(text))

    def test_a_send_that_is_not_gated_on_the_kept_apk_is_refused(self):
        # The manifest step ends a delivery with nothing to send, and the send step has to honour
        # that: without its gate it runs with an empty path and fails a delivery that was correctly
        # skipped. On 7c33ea81 the opposite mistake happened - a kept APK was never delivered
        # because the run's conclusion, not the artifact, decided.
        text = self.text().replace("        if: steps.manifest.outputs.apk != ''\n", "", 1)
        self.assertFalse(self.trusted(text))


if __name__ == "__main__":
    unittest.main()
