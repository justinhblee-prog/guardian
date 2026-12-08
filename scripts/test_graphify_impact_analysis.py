import unittest

from scripts.graphify_impact_analysis import analyze_impact, render_report


class GraphifyImpactTests(unittest.TestCase):
    def test_reports_three_hop_impact_and_unmatched_files(self):
        graph = {
            "built_at_commit": "abc123",
            "nodes": [
                {"id": "a", "source_file": "server/api.mjs"},
                {"id": "b", "source_file": "server/core.mjs"},
                {"id": "c", "source_file": "server/store.mjs"},
                {"id": "d", "source_file": "server/test/api.test.mjs"},
            ],
            "links": [
                {"source": "a", "target": "b", "relation": "imports"},
                {"source": "b", "target": "c", "relation": "calls"},
                {"source": "c", "target": "d", "relation": "references"},
            ],
        }
        result = analyze_impact(graph, ["server/api.mjs", "untracked/file.txt"], depth=3)
        self.assertEqual(len(result["impacted_files"]), 3)
        self.assertEqual(result["graph_unmatched_changed_files"], ["untracked/file.txt"])
        self.assertIn("server/test/api.test.mjs", render_report(result))

    def test_rejects_depth_above_three(self):
        with self.assertRaises(ValueError):
            analyze_impact({"nodes": [], "links": []}, [], depth=4)


if __name__ == "__main__":
    unittest.main()
