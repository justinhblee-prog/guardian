import tempfile
import unittest
from pathlib import Path

from scripts.graphify_regression_scope import is_test, select_regression_scope


class GraphifyRegressionScopeTests(unittest.TestCase):
    def test_recognizes_android_node_and_python_tests(self):
        self.assertTrue(is_test("android/app/src/test/java/com/example/FooTest.kt"))
        self.assertTrue(is_test("server/license-api/test/admin.test.mjs"))
        self.assertTrue(is_test("scripts/test_guardian.py"))

    def test_does_not_classify_production_source_as_test(self):
        self.assertFalse(is_test("android/app/src/main/java/com/example/Foo.kt"))
        self.assertFalse(is_test("server/license-api/src/index.mjs"))
        self.assertFalse(is_test("scripts/graphify_regression_scope.py"))

    def test_selects_test_reached_within_three_dependency_hops(self):
        graph = {
            "nodes": [
                {"id": "a", "source_file": "android/app/src/main/java/Foo.kt"},
                {"id": "b", "source_file": "android/app/src/main/java/Bar.kt"},
                {"id": "c", "source_file": "android/app/src/main/java/Baz.kt"},
                {"id": "d", "source_file": "android/app/src/test/java/FooTest.kt"},
            ],
            "links": [
                {"source": "a", "target": "b", "relation": "calls"},
                {"source": "b", "target": "c", "relation": "uses"},
                {"source": "c", "target": "d", "relation": "references"},
            ],
        }
        result = select_regression_scope(graph, ["android/app/src/main/java/Foo.kt"], depth=3)
        self.assertIn("android/app/src/test/java/FooTest.kt", result["selected_regression_tests"])
        self.assertTrue(result["regression_domains"]["android_unit"])

    def test_changed_test_is_selected_directly(self):
        graph = {"nodes": [], "links": []}
        path = "scripts/test_guardian.py"
        result = select_regression_scope(graph, [path])
        self.assertIn(path, result["selected_regression_tests"])

    def test_platform_fallback_scans_repository_when_graph_has_no_test_edges(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            android_test = root / "android/app/src/test/java/FooTest.kt"
            python_test = root / "scripts/test_guardian.py"
            android_test.parent.mkdir(parents=True)
            python_test.parent.mkdir(parents=True)
            android_test.write_text("class FooTest", encoding="utf-8")
            python_test.write_text("def test_guardian(): pass", encoding="utf-8")
            graph = {"nodes": [{"id": "source", "source_file": "android/app/src/main/java/Foo.kt"}], "links": []}
            result = select_regression_scope(
                graph,
                ["android/app/src/main/java/Foo.kt", "scripts/guardian.py"],
                repo_root=root,
            )
            self.assertIn("android/app/src/test/java/FooTest.kt", result["selected_regression_tests"])
            self.assertIn("scripts/test_guardian.py", result["selected_regression_tests"])
            self.assertEqual(set(result["fallback_platforms"]), {"android", "scripts"})

    def test_server_fallback_scans_nested_node_test_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            server_test = root / "server/license-api/test/smoke.test.mjs"
            server_test.parent.mkdir(parents=True)
            server_test.write_text("import test from 'node:test'", encoding="utf-8")
            graph = {"nodes": [{"id": "source", "source_file": "server/license-api/src/index.mjs"}], "links": []}
            result = select_regression_scope(
                graph,
                ["server/license-api/src/index.mjs"],
                repo_root=root,
            )
            self.assertIn("server/license-api/test/smoke.test.mjs", result["selected_regression_tests"])
            self.assertEqual(result["fallback_platforms"], ["server"])

    def test_shared_code_change_falls_back_to_android_and_server_suites(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            android_test = root / "android/app/src/test/java/SharedTest.kt"
            server_test = root / "server/license-api/test/shared.test.mjs"
            android_test.parent.mkdir(parents=True)
            server_test.parent.mkdir(parents=True)
            android_test.write_text("class SharedTest", encoding="utf-8")
            server_test.write_text("import test from 'node:test'", encoding="utf-8")
            result = select_regression_scope(
                {"nodes": [], "links": []},
                ["shared/filter-contract.json"],
                repo_root=root,
            )
            self.assertIn("android/app/src/test/java/SharedTest.kt", result["selected_regression_tests"])
            self.assertIn("server/license-api/test/shared.test.mjs", result["selected_regression_tests"])
            self.assertEqual(set(result["fallback_platforms"]), {"android", "server"})

    def test_rejects_depth_above_three(self):
        with self.assertRaises(ValueError):
            select_regression_scope({"nodes": [], "links": []}, [], depth=4)


if __name__ == "__main__":
    unittest.main()
