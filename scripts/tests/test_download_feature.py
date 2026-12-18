#!/usr/bin/env python3
"""Static and pure-JVM regression checks for episode download handoff."""

from pathlib import Path
import subprocess
import tempfile
import textwrap
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
ANDROID_NS = "http://schemas.android.com/apk/res/android"


def android_id(element):
    return element.get(f"{{{ANDROID_NS}}}id", "").removeprefix("@+id/").removeprefix("@id/")


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def source(path):
    return (ROOT / path).read_text(encoding="utf-8")


def check_xml_contracts():
    manifest = ET.parse(ROOT / "app/src/main/AndroidManifest.xml").getroot()
    packages = {node.get(f"{{{ANDROID_NS}}}name") for node in manifest.iter("package")}
    require("idm.internet.download.manager.plus" in packages, "Manifest must query 1DM+")

    for relative in (
        "app/src/leanback/res/layout/activity_setting_enhance.xml",
        "app/src/mobile/res/layout/fragment_setting_enhance.xml",
    ):
        root = ET.parse(ROOT / relative).getroot()
        ids = [android_id(node) for node in root.iter()]
        require(ids.index("downloadAdblock") < ids.index("downloadSetting") < ids.index("offlineDownload"), f"download setting order: {relative}")

    string_files = (
        "app/src/main/res/values/strings.xml",
        "app/src/main/res/values-zh-rCN/strings.xml",
        "app/src/main/res/values-zh-rTW/strings.xml",
    )
    required = {
        "setting_download_adblock",
        "setting_download_manager",
        "download_manager_app",
        "download_manager_1dm",
        "download_manager_1dm_editor",
        "download_manager_1dm_direct",
        "download_manager_1dm_force",
        "download_manager_1dm_missing",
        "download_manager_1dm_failed",
        "offline_download_loading",
    }
    for relative in string_files:
        names = {node.get("name") for node in ET.parse(ROOT / relative).getroot().findall("string")}
        require(required <= names, f"missing download strings: {relative}")


def check_lifecycle_and_intent_contracts():
    dialog = source("app/src/main/java/com/fongmi/android/tv/ui/dialog/OfflineDownloadDialog.java")
    required_fragments = (
        "new EpisodeDownloadRequest(activity, title, key, flag, episodeUrl).start()",
        "DefaultLifecycleObserver",
        "Task.submit(this::resolve)",
        "ParseJob.create(this).start(result, result.shouldUseParse())",
        "parseJob.stop()",
        "activity.isDestroyed()",
        'Intent.ACTION_VIEW',
        'new ComponentName("idm.internet.download.manager.plus", "idm.internet.download.manager.Downloader")',
        'intent.setData(Uri.parse(clean))',
        'intent.putExtra("headers", bundle)',
        'intent.putExtra("extra_headers", bundle)',
        'intent.putExtra("android.media.intent.extra.HTTP_HEADERS", bundle)',
        'putHeaderExtra(intent, headers, "Cookie", "extra_cookies")',
        'putHeaderExtra(intent, headers, "Referer", "extra_referer")',
        'putHeaderExtra(intent, headers, "User-Agent", "extra_useragent")',
        'intent.putExtra("extra_filename"',
        'intent.putExtra("force_editor", DownloadSetting.isForceEditor())',
        '"ua".equalsIgnoreCase(entry.getKey()) ? "User-Agent" : entry.getKey()',
        '"User-Agent".equals(wanted) && entry.getKey() != null && "ua".equalsIgnoreCase(entry.getKey())',
        "HlsDownloadProxy.get().prepare(clean, headers",
        "HlsDownloadProxy.get().release(proxyUrl)",
        "isHlsUrl(clean)",
        "DownloadSetting.isAdblock()",
    )
    for fragment in required_fragments:
        require(fragment in dialog, f"missing contract: {fragment}")

    setting = source("app/src/main/java/com/fongmi/android/tv/setting/DownloadSetting.java")
    require("public static final int APP = 0;" in setting, "APP downloader constant")
    require("public static final int ONE_DM_PLUS = 1;" in setting, "1DM+ downloader constant")
    require("Prefers.getInt(KEY_DOWNLOADER, APP)" in setting, "built-in downloader default")
    require('Prefers.getBoolean(KEY_ADBLOCK, true)' in setting, "download adblock default")
    require('KEY_ADBLOCK = "download_adblock"' in setting, "download adblock key")

    proxy = source("app/src/main/java/androidx/media3/mpvplayer/HlsDownloadProxy.java")
    for fragment in (
        "HlsAdsParser.process(text)",
        "newToken()",
        "IDLE_TIMEOUT_MS",
        "MAX_SESSION_MS",
        "sanitize(headers)",
        "HlsPlaylistRewriter.rewrite",
        "EXT-X-ENDLIST",
    ):
        require(fragment in proxy, f"missing HLS proxy contract: {fragment}")

    leanback_adapter = source("app/src/leanback/java/com/fongmi/android/tv/ui/adapter/EpisodeAdapter.java")
    require("event.getRepeatCount() > 0" in leanback_adapter, "TV long-press repeat handling")
    require("mListener.onItemLongClick(item)" in leanback_adapter, "TV long-press callback")
    for relative in (
        "app/src/mobile/java/com/fongmi/android/tv/ui/holder/EpisodeGridHolder.java",
        "app/src/mobile/java/com/fongmi/android/tv/ui/holder/EpisodeHoriHolder.java",
    ):
        require("setOnLongClickListener" in source(relative), f"mobile long click: {relative}")
    for relative in (
        "app/src/mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java",
        "app/src/leanback/java/com/fongmi/android/tv/ui/activity/VideoActivity.java",
    ):
        text = source(relative)
        require("void onItemLongClick(Episode item)" in text, f"activity callback: {relative}")
        require("OfflineDownloadDialog.enqueueEpisode" in text, f"episode enqueue: {relative}")


def check_url_policy_on_jvm():
    java_source = ROOT / "app/src/main/java/com/fongmi/android/tv/download/OfflineDownloadUrl.java"
    harness = textwrap.dedent(
        """
        import com.fongmi.android.tv.download.OfflineDownloadUrl;

        public class OfflineDownloadUrlHarness {
            private static void check(String url, boolean expected) {
                boolean actual = OfflineDownloadUrl.isDownloadable(url);
                if (actual != expected) throw new AssertionError(url + " -> " + actual);
            }
            public static void main(String[] args) {
                check("https://cdn.example.test/video.m3u8", true);
                check("https://cdn.example.test/manifest.mpd?token=x", true);
                check("http://media.example.test/video", true);
                check("ftp://media.example.test/video", false);
                check("https://localhost:9978/video", false);
                check("http://127.0.0.1:9978/video", false);
                check("https://[::1]:9978/video", false);
                check("https://[2001:db8::10]/video", true);
                check("https://", false);
                check("  https://cdn.example.test/file  ", true);
            }
        }
        """
    )
    with tempfile.TemporaryDirectory(prefix="webhtv-download-jvm-") as directory:
        out = Path(directory)
        harness_file = out / "OfflineDownloadUrlHarness.java"
        harness_file.write_text(harness, encoding="utf-8")
        subprocess.run(
            ["javac", "-d", str(out), str(java_source), str(harness_file)],
            check=True,
            cwd=ROOT,
            capture_output=True,
            text=True,
        )
        subprocess.run(
            ["java", "-cp", str(out), "OfflineDownloadUrlHarness"],
            check=True,
            cwd=ROOT,
            capture_output=True,
            text=True,
        )


def main():
    check_xml_contracts()
    check_lifecycle_and_intent_contracts()
    check_url_policy_on_jvm()
    print("download feature regression: PASS (XML, lifecycle/Intent contracts, pure JVM URL policy)")


if __name__ == "__main__":
    main()
