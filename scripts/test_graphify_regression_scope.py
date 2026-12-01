import json
import tempfile
import unittest
from pathlib import Path
from scripts.graphify_regression_scope import is_test


class GraphifyRegressionScopeTests(unittest.TestCase):
    def test_recognizes_android_and_python_tests(self):
        self.assertTrue(is_test("android/app/src/test/java/com/example/FooTest.kt"))
        self.assertTrue(is_test("scripts/test_guardian.py"))

    def test_does_not_classify_production_source_as_test(self):
        self.assertFalse(is_test("android/app/src/main/java/com/example/Foo.kt"))
        self.assertFalse(is_test("server/license-api/index.mjs"))


if __name__ == "__main__":
    unittest.main()
