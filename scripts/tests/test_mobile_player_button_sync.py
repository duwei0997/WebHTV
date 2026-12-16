#!/usr/bin/env python3
"""Static regression for Mobile player-button settings/action-bar wiring."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
SETTING = ROOT / "app/src/main/java/com/fongmi/android/tv/setting/PlayerButtonSetting.java"
ACTIVITY = ROOT / "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java"
LAYOUT = ROOT / "app/src/mobile/res/layout/view_control_vod_action.xml"
STRINGS = ROOT / "app/src/main/res/values-zh-rCN/strings.xml"

setting = SETTING.read_text()
activity = ACTIVITY.read_text()
layout = LAYOUT.read_text()

# Read only the actual DEFAULT declaration (not Item.withVisible's constructor).
start = setting.index("private static final List<Item> DEFAULT = List.of(")
end = setting.index("\n            new Item(CHANGE,", start) + len("\n            new Item(CHANGE, R.string.play_change));")
block = setting[start:end]
configured = set(re.findall(r"new Item\(([A-Z][A-Z0-9_]*),\s*R\.string\.", block))
unsupported = {"FULLSCREEN", "CODEC_CAPABILITY", "TIMER", "CAST", "PAN_DIAGNOSTIC", "IMMERSIVE_AUDIO"}
expected = configured - unsupported

mapping = dict(re.findall(
    r"addActionButton\(PlayerButtonSetting\.([A-Z][A-Z0-9_]*),\s*mBinding\.control\.action\.([A-Za-z0-9_]+)\)",
    activity,
))

root = ET.fromstring(layout)
android = "{http://schemas.android.com/apk/res/android}"
container = next(e for e in root.iter() if e.attrib.get(android + "id") == "@+id/container")
layout_ids = {
    e.attrib[android + "id"].removeprefix("@+id/")
    for e in container
    if android + "id" in e.attrib
}

assert expected == set(mapping), (
    f"Mobile setting/action mapping differs: missing={sorted(expected - set(mapping))}, "
    f"extra={sorted(set(mapping) - expected)}"
)
missing_layout = {key: value for key, value in mapping.items() if value not in layout_ids}
assert not missing_layout, f"Action views absent from Mobile VOD action layout: {missing_layout}"

resume = activity[activity.index("protected void onResume()") : activity.index("public void onConfigurationChanged", activity.index("protected void onResume()"))]
assert "refreshActionButtonsFromPreferences();" in resume, "onResume must refresh saved button order/visibility"
refresh_start = activity.index("private void refreshActionButtonsFromPreferences()")
refresh_end = activity.index("private void syncFullscreenForOrientation", refresh_start)
refresh = activity[refresh_start:refresh_end]
assert "PlayerButtonSetting.applyOrder(mBinding.control.action.container, mActionButtons);" in refresh
assert "if (service() != null) applyActionButtonVisibility();" in refresh

resources = ET.parse(STRINGS).getroot()
labels = {item.attrib.get("name"): item.text or "" for item in resources.findall("string")}
assert labels.get("player_button_config") == "点播底栏按钮"
assert "仅控制点播全屏底栏顺序与显隐" in labels.get("player_button_config_summary", "")

print(f"PASS: Mobile VOD settings={len(expected)}, Activity mappings={len(mapping)}, XML action views={len(layout_ids)}")
print("PASS: resumed Activity reapplies configured order and service-backed visibility")
