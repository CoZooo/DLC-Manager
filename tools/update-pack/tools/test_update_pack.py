import os
import unittest
from unittest.mock import patch

import generate_update_pack as pack
from dc_reader import _command, read_dc, read_version


class UpdatePackTest(unittest.TestCase):
    def test_explicit_native_reader_rejects_relative_or_missing_paths(self):
        for reader in ("", "dc-reader", "./tools/dc-reader", "/no/such/binary/dc-reader"):
            with patch.dict(os.environ, {"DLC_DC_READER": reader}):
                with self.assertRaisesRegex(RuntimeError, "DLC_DC_READER"):
                    _command()

    def test_dynamic_schema_validates_nested_categories_without_persisting_between_reads(self):
        schema = {"profiles": [{"id": "demo", "categories": [
            {"path": ["items", "*"], "fields": [{"name": "count", "type": "integer", "required": True}]}
        ]}]}
        with self.assertRaisesRegex(ValueError, r"items\.sample\.count"):
            read_dc("[items.sample]\ncount = 'one'", "test.dc", schema=schema, profile="demo")
        with self.assertRaisesRegex(ValueError, "Unknown DC profile"):
            read_dc("x = 1", "test.dc", schema=schema, profile="other")
        values = read_dc("[items.sample]\ncount = 1", "test.dc", schema=schema, profile="demo")
        self.assertEqual(values, {"items": {"sample": {"count": 1}}})
        values = read_dc("[items.sample]\ncount = ['one', [2, false]]", "test.dc")
        self.assertEqual(values, {"items": {"sample": {"count": ["one", [2, False]]}}})

    def test_config_diff_preserves_dc_values_and_round_trips_the_manifest(self):
        path = "DLC/remote/sample.dc"
        before = "[Basic]\nIdentifier = '示例'\ndependencies = ['a']\n"
        after = before.replace("['a']", "[\n  'a'\n  'b' # second\n]") + '''
[download]
directUrl = "https://example.org/file#1" // comment
[DisplayName]
zh_cn = """示例
第二行"""
'''
        with patch.object(pack, "path_exists_at_ref", return_value=True), patch.object(
            pack, "read_file_at_ref", side_effect=[before.encode(), after.encode()]
        ):
            remote, required, info, presets, converted = pack.build_auto_update_ops("old", "new", [path])
        self.assertEqual(converted, {path})
        self.assertEqual(remote["示例"]["basic.dependencies"], ["a", "b"])
        self.assertEqual(remote["示例"]["directUrl"], "https://example.org/file#1")
        self.assertEqual(remote["示例"]["DisplayName.zh_cn"], "示例\n第二行")
        manifest = pack.render_update_dc(
            platform="client", version="1", version_new="2", update_dlcm="", changelog="Test",
            add_paths=[], del_paths=[], remote_updates=remote, required_updates=required,
            info_updates=info, preset_updates=presets,
        )
        self.assertEqual(read_dc(manifest, "update.dc")["version"]["version_new"], "2")

    def test_version_reads_root_with_legacy_alias_and_ignores_nested_fields(self):
        self.assertEqual(read_version("\ufeffbase = '1.2.3' # old\n", "version.dc"), "1.2.3")
        self.assertEqual(read_version("Version = '2.0'\n[info]\nversion = 'other'", "version.dc"), "2.0")
        self.assertIsNone(read_version("[info]\nversion='nested'", "version.dc"))
        with self.assertRaises(ValueError):
            read_version('version = "1.0\\nextra=oops"', "version.dc")

    def test_invalid_dc_is_not_reinterpreted_as_legacy_input(self):
        with self.assertRaisesRegex(ValueError, "sample.dc"):
            pack.parse_config_flat_map("[basic]\ndependencies = [", "sample.dc")
        self.assertEqual(pack.parse_config_flat_map("identifier: 'id'", "old.conf")["basic.identifier"], "id")
        self.assertEqual(read_dc("x = [.5, +2, false, null]", "sample.dc")["x"], [0.5, 2, False, None])

    def test_desktop_assets_are_packaged_as_files_without_manager_state(self):
        assets = {"config/dlc_manager/desktop/extension.dc", "config/dlc_manager/desktop/info/pages.dc",
                  "config/dlc_manager/desktop/index.html"}
        ignored = {"config/dlc_manager/desktop.dc", "config/dlc_manager/update_skip.dc", "tools/update-pack/tools/DcReader.java"}
        added, deleted = pack.filter_paths(assets | ignored, assets | ignored)
        self.assertEqual(set(added), assets)
        self.assertEqual(set(deleted), assets)
        self.assertFalse(any(pack.is_remote_required_config(path) for path in assets))


if __name__ == "__main__":
    unittest.main()
