"""Verify the phone's actual view hierarchy and the ownership of its one composer."""
from pathlib import Path
import unittest
from xml.etree import ElementTree as ET

RES = Path(__file__).resolve().parents[1] / "app/src/main/res/layout"
ANDROID = "{http://schemas.android.com/apk/res/android}"

def with_id(node, name):
    matches = [el for el in node.iter() if el.get(ANDROID + "id") == "@+id/" + name]
    assert len(matches) == 1, (name, len(matches))
    return matches[0]

class PhoneHomeLayoutTest(unittest.TestCase):
    def test_catalog_and_composer_remain_separate_when_body_scrolls(self):
        root = ET.parse(RES / "activity_main.xml").getroot()
        layout = with_id(root, "phone_home")
        body = with_id(layout, "home_body")
        composer = with_id(layout, "home_composer")
        self.assertEqual(list(layout)[-1], composer)
        self.assertEqual(body.get(ANDROID + "layout_weight"), "1")
        self.assertNotIn(composer, list(body.iter()))
        self.assertIn(with_id(body, "agent_list"), list(body.iter()))
        self.assertEqual(with_id(body, "portal_tools").get(ANDROID + "visibility"), "gone")

    def test_enrollment_is_reachable_before_opening_tools_or_sending_work(self):
        home = with_id(ET.parse(RES / "activity_main.xml").getroot(), "phone_home")
        setup = with_id(home, "device_setup")
        self.assertIn(setup, list(home))
        self.assertLess(list(home).index(setup), list(home).index(with_id(home, "home_body")))
        self.assertTrue(with_id(ET.parse(RES / "device_enrollment.xml").getroot(), "setup_action").tag.endswith("Button"))

    def test_signup_and_home_embed_the_same_permission_panel(self):
        home = with_id(ET.parse(RES / "activity_main.xml").getroot(), "device_setup")
        self.assertEqual(home.get("layout"), "@layout/device_enrollment")
        account = (RES.parents[1] / "java/earth/plugin/android/VoiceSettingsActivity.java").read_text()
        self.assertIn("R.layout.device_enrollment", account)

    def test_row_and_wordmark_use_plugin_visual_tokens(self):
        row = ET.parse(RES / "item_phone_agent.xml").getroot()
        self.assertEqual(with_id(row, "avatar").get(ANDROID + "importantForAccessibility"), "no")
        title = with_id(row, "title")
        self.assertEqual(title.get(ANDROID + "fontFamily"), "@font/plugin_poppins_semibold")
        self.assertEqual(title.get(ANDROID + "textColor"), "@color/ink")
        self.assertEqual(with_id(row, "detail").get(ANDROID + "textColor"), "@color/home_quiet")
        brand = ET.parse(RES.parent / "values/phone_home.xml").find(".//string[@name='home_brand']")
        self.assertEqual("".join(brand.itertext()), "plugin")
        self.assertEqual(brand.find("font").text, "in")

    def test_wide_reading_column_and_portal_tool_contrast(self):
        root = ET.parse(RES / "activity_main.xml").getroot()
        home = with_id(root, "phone_home")
        self.assertEqual(home.get(ANDROID + "layout_width"), "@dimen/home_column_width")
        self.assertEqual(home.get(ANDROID + "layout_gravity"), "center_horizontal")
        wide = ET.parse(RES.parent / "values-w720dp/home_dimensions.xml")
        self.assertEqual(wide.find(".//dimen[@name='home_column_width']").text, "680dp")
        self.assertEqual(with_id(home, "portal_tools").get(ANDROID + "background"), "@color/background_primary")

    def test_detail_copy_controls_still_reach_the_clipboard_actions(self):
        details = (RES.parents[1] / "java/earth/plugin/portal/ui/taskprompt/TaskDetailsActivity.kt").read_text()
        layout = ET.parse(RES / "activity_task_details.xml").getroot()
        for kind in ("prompt", "metadata"):
            with_id(layout, "task_details_copy_" + kind + "_button")
            self.assertRegex(details, rf"copy{kind.title()}Button\.setOnClickListener\s*\{{\s*copy{kind.title()}ToClipboard\(\)")

    def test_trigger_override_exposes_and_reads_the_supported_budget(self):
        editor = (RES.parents[1] / "java/earth/plugin/portal/ui/triggers/TriggerRuleEditorActivity.kt").read_text()
        self.assertIn("settingsController.showStepBudgetOnly()", editor)
        self.assertIn("settingsController.stepBudgetOrShowError()", editor)
        self.assertNotIn("switchOverrideTaskSettings.isEnabled = seed.taskSettingsOverride != null", editor)

    def test_tools_and_home_share_exactly_one_input_microphone_and_send(self):
        card = ET.parse(RES / "view_task_prompt_card.xml").getroot()
        composer = ET.parse(RES / "view_phone_composer.xml").getroot()
        ids = ["task_prompt_input", "task_dictate", "task_prompt_submit_button"]
        for name in ids:
            with_id(composer, name)
            self.assertFalse(any(x.get(ANDROID + "id") == "@+id/" + name for x in card.iter()))
        for name in ["task_voice_settings", "task_prompt_history_button", "task_prompt_return_to_portal_switch", "task_prompt_cancel_button"]:
            with_id(card, name)

if __name__ == "__main__":
    unittest.main()
