"""Local checks for release APK identity and Play Protect report generation."""
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import preview
import quest_package


APK = "Torsher-Touch-1.11.0-preview9.apk"
INFO = """package: name='local.torsher.touch' versionCode='101100009' versionName='1.11.0'
sdkVersion:'24'
targetSdkVersion:'36'
uses-permission: name='android.permission.INTERNET'
"""
STABLE = ("1.11.0", 101100099, "Torsher-Touch-1.11.0.apk")
PREVIEW = ("1.11.0", 101100009, APK)
OLDER_STABLE = ("1.10.0", 101000099, "Torsher-Touch-1.10.0.apk")
NUMBERED = ("1.11.0-001", 101100100, "Torsher-Touch-1.11.0-001.apk")
PREVIOUS = ("1.12.0-004", 101100115, "Torsher-Touch-1.12.0-004.apk")
UNIFIED = ("1.12.0-005", 101100116, "Torsher-Touch-1.12.0-005.apk")
SIGNER = f"Signer #1 certificate SHA-256 digest: {preview.CERT}\n"


def write_candidate(directory, release, variant=preview.PHONE):
    version, code, _ = release
    package = preview.PACKAGES[variant]
    filename = preview.release_filename(version, code, variant)
    build = directory / variant
    build.mkdir()
    built = build / ("app-vr-unsigned.apk" if variant == preview.VR else "built.apk")
    signed = directory / filename
    entries = {"classes.dex": package}
    if variant == preview.VR:
        entries.update({
            "assets/licenses/tucaVR-MIT.txt": (quest_package.ROOT / "app/src/vr/assets/licenses/tucaVR-MIT.txt").read_bytes(),
            "assets/privacy.md": (quest_package.ROOT / "PRIVACY.md").read_bytes(),
            "assets/privacy-en.md": (quest_package.ROOT / "docs/privacy-en.md").read_bytes(),
            "assets/licenses/artifacts.json": json.dumps([{"artifactId": "openxr_loader_for_android"}]),
        })
        for abi in ("arm64-v8a", "x86_64"):
            for lib in ("torsher_vr", "openxr_loader"):
                entries[f"lib/{abi}/lib{lib}.so"] = b"\x7fELF"
    for path in (built, signed):
        with ZipFile(path, "w") as archive:
            for name, value in entries.items():
                archive.writestr(name, value)
            archive.writestr("META-INF/version-control-info.textproto", path.name)
    (build / "output-metadata.json").write_text(json.dumps({
        "applicationId": package,
        "elements": [{"versionName": version, "versionCode": code, "outputFile": built.name}],
    }))
    entry = f"{sha256(signed.read_bytes()).hexdigest()}  {filename}"
    badging = INFO.replace("local.torsher.touch", package).replace("101100009", str(code)).replace("1.11.0", version)
    if code >= 101100112:
        badging += f"uses-permission: name='{preview.INSTALL_PERMISSION}'\n"
    if variant == preview.TV and code >= 101100113:
        badging += "uses-permission: name='com.android.providers.tv.permission.WRITE_EPG_DATA'\n"
    if variant == preview.VR:
        badging = badging.replace("sdkVersion:", "minSdkVersion:")
        badging += quest_package.PANEL + "\n"
        for permission in quest_package.VR_PERMISSIONS:
            badging += f"uses-permission: name='{permission}'\n"
    return signed, entry, badging


class PreviewTest(unittest.TestCase):
    def test_exact_filenames_and_independent_android_counter(self):
        for version in ("1.11.0-001", "1.11.0-002", "1.11.0-003-beta1", "1.12.0-001"):
            for variant, prefix in ((preview.PHONE, "Torsher-Touch"), (preview.TV, "Torsher-Touch-TV"),
                                    (preview.VR, "Touch-VR")):
                with self.subTest(version=version, variant=variant):
                    name = f"{prefix}-{version}.apk"
                    self.assertEqual(preview.release_filename(version, 101100101, variant), name)
        for version in ("1.11.0-1", "1.11.0-000", "01.11.0-001", "1.11.0-1000",
                        "1.11.0-001-beta0", "1.11.0-001-beta01", "1.11.0-001-beta99", "1.11.0-001/x"):
            with self.subTest(version=version), self.assertRaises(ValueError):
                preview.release_filename(version, 101100100, preview.PHONE)

    def test_upgrade_order_across_beta_stable_and_server_changes(self):
        def build(name, code=101100100):
            return {"versionName": name, "versionCode": code}

        versions = ["1.11.0", "1.11.0-001", "1.11.0-002-beta1", "1.11.0-002-beta10",
                    "1.11.0-002", "1.11.0-003", "1.11.1-001", "1.12.0-001-beta1"]
        for code, (before, after) in enumerate(zip(versions, versions[1:]), 101100099):
            preview.check_upgrade(build(before, code), build(after, code + 1))
        for before, after in (("1.11.0", "1.11.0-002"), ("1.11.0-001", "1.12.0-002"),
                              ("1.11.0-002", "1.11.0-001"), ("1.11.0-002", "1.11.0-002-beta2"),
                              ("1.11.0-002-beta10", "1.11.0-002-beta9"), ("1.12.0-001", "1.11.0-001")):
            with self.subTest(before=before, after=after), self.assertRaises(ValueError):
                preview.check_upgrade(build(before), build(after, 101100101))
        with self.assertRaisesRegex(ValueError, "versionCode"):
            preview.check_upgrade(build("1.11.0-001"), build("1.11.0-002"))

    @patch.dict(preview.os.environ, ANDROID_HOME="/fake-sdk")
    def test_staged_pair_updates_both_legacy_packages_without_changing_the_archive(self):
        with TemporaryDirectory() as temp:
            directory = Path(temp)
            archive = directory / "archive"
            archive.mkdir()
            data = {}
            entries = []
            for variant in (preview.PHONE, preview.TV):
                for root, release in ((archive, STABLE), (directory, NUMBERED)):
                    apk, entry, badging = write_candidate(root, release, variant)
                    data[apk.name] = badging
                    if root == archive:
                        entries.append(entry)
            manifest = archive / "SHA256SUMS.txt"
            original = "\n".join(entries) + "\n"
            manifest.write_text(original)

            def check_output(command, *, text):
                if command[0].name == "apksigner":
                    return SIGNER
                return data[command[-1].name]

            with patch.object(preview, "DOWNLOADS", archive), \
                 patch.object(preview.subprocess, "check_output", side_effect=check_output):
                staging = directory / "stage"
                pair = preview.stage(directory, staging)
                self.assertEqual([apk.name for apk in pair],
                                 ["Torsher-Touch-1.11.0-001.apk", "Torsher-Touch-TV-1.11.0-001.apk"])
                self.assertEqual(manifest.read_text(), original)
                with self.assertRaises(FileExistsError):
                    preview.stage(directory, staging)
                for apk in pair:
                    (archive / apk.name).write_bytes(apk.read_bytes())
                manifest.write_text(original + (staging / "SHA256SUMS.txt").read_text())
                self.assertEqual(preview.candidates(directory), tuple(archive / apk.name for apk in pair))
                tv = pair[1]
                data[tv.name] = data[tv.name].replace("101100100", "101100101")
                with self.assertRaisesRegex(ValueError, "versionCode"):
                    preview.candidates(directory)

    def test_mobile_and_tv_must_be_named_for_their_package(self):
        mobile = preview.identity(INFO, APK)
        self.assertEqual((101100009, 24, 36), (mobile["versionCode"], mobile["minSdk"], mobile["targetSdk"]))
        tv = INFO.replace("touch'", "touch.tv'")
        self.assertEqual("local.torsher.touch.tv", preview.identity(tv, APK.replace("Touch", "Touch-TV"))["package"])
        with self.assertRaises(ValueError):
            preview.identity(tv, APK)

    def test_direct_update_permission_starts_with_beta9(self):
        install = "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'\n"
        new = INFO.replace("101100009", "101100112").replace("1.11.0", "1.12.0-002-beta9")
        name = "Torsher-Touch-1.12.0-002-beta9.apk"
        preview.identity(new + install, name)
        with self.assertRaisesRegex(ValueError, "permissions"):
            preview.identity(new, name)
        with self.assertRaisesRegex(ValueError, "permissions"):
            preview.identity(INFO + install, APK)

    def test_only_tv_builds_publish_launcher_programs(self):
        new = INFO.replace("101100009", "101100113").replace("1.11.0", "1.12.0-002")
        new += "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'\n"
        tv = new.replace("local.torsher.touch", "local.torsher.touch.tv")
        grant = "uses-permission: name='com.android.providers.tv.permission.WRITE_EPG_DATA'\n"
        name = "Torsher-Touch-TV-1.12.0-002.apk"
        preview.identity(tv + grant, name)
        with self.assertRaisesRegex(ValueError, "permissions"):
            preview.identity(tv + grant + grant.replace("WRITE_EPG", "READ_EPG"), name)
        with self.assertRaisesRegex(ValueError, "permissions"):
            preview.identity(tv, name)
        with self.assertRaisesRegex(ValueError, "permissions"):
            preview.identity(new + grant, name.replace("-TV-", "-"))

    def test_rejects_mismatched_metadata_debug_and_new_permissions(self):
        for bad in (INFO.replace("100009", "100008"), INFO.replace("1.11.0", "1.10.0"),
                    INFO.replace("local.torsher", "other.client"), INFO + "application-debuggable\n",
                    INFO + "uses-permission-sdk-23: name='android.permission.READ_SMS'\n"):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                preview.identity(bad, APK)

    def test_preview_increment_bounds_and_stable_name(self):
        for number in (1, 98):
            with self.subTest(number=number):
                version_code = 101100000 + number
                badging = INFO.replace("101100009", str(version_code))
                filename = f"Torsher-Touch-1.11.0-preview{number}.apk"
                self.assertEqual(preview.identity(badging, filename)["versionCode"], version_code)
                with self.assertRaises(ValueError):
                    preview.identity(badging, STABLE[2])
        for number in (0, 99):
            with self.subTest(number=number), self.assertRaises(ValueError):
                preview.identity(INFO.replace("101100009", str(101100000 + number)),
                                 f"Torsher-Touch-1.11.0-preview{number}.apk")

    @patch.dict(preview.os.environ, ANDROID_HOME="/fake-sdk")
    def test_candidate_pairs_must_match(self):
        for phone_release, tv_release in ((STABLE, STABLE), (PREVIEW, PREVIEW),
                                          (STABLE, PREVIEW), (STABLE, OLDER_STABLE)):
            with self.subTest(phone=phone_release, tv=tv_release), TemporaryDirectory() as temp:
                directory = Path(temp)
                phone, phone_entry, phone_badging = write_candidate(directory, phone_release)
                tv, tv_entry, tv_badging = write_candidate(directory, tv_release, preview.TV)
                (directory / "SHA256SUMS.txt").write_text(f"{phone_entry}\n{tv_entry}\n")
                badging = {phone: phone_badging, tv: tv_badging}

                def check_output(command, *, text):
                    if command[0].name == "apksigner":
                        return SIGNER
                    return badging[command[-1]]

                with patch.object(preview, "DOWNLOADS", directory), \
                     patch.object(preview.subprocess, "check_output", side_effect=check_output):
                    if phone_release == tv_release:
                        self.assertEqual(preview.candidates(directory), (phone, tv))
                        self.assertEqual(preview.review(phone)["versionCode"], phone_release[1])
                    else:
                        with self.assertRaisesRegex(ValueError, "same release"):
                            preview.candidates(directory)

    @patch.dict(preview.os.environ, ANDROID_HOME="/fake-sdk")
    @patch.object(quest_package.subprocess, "run")
    def test_unified_build_stage_and_candidates_verify_three_apks_in_order(self, align):
        with TemporaryDirectory() as temp:
            directory = Path(temp)
            archive = directory / "archive"
            archive.mkdir()
            names = ("Torsher-Touch-1.12.0-005.apk", "Torsher-Touch-TV-1.12.0-005.apk", "Touch-VR-1.12.0-005.apk")
            badging_by_name, badging_by_build = {}, {}
            previous_entries = []
            for variant in (preview.PHONE, preview.TV, preview.VR):
                if variant != preview.VR:
                    previous, previous_entry, badging = write_candidate(archive, PREVIOUS, variant)
                    previous_entries.append(previous_entry)
                    badging_by_name[previous.name] = badging
                apk, _, badging = write_candidate(directory, UNIFIED, variant)
                badging_by_name[apk.name] = badging
                built, _, _, _ = preview.built_apk(directory, variant)
                badging_by_build[built] = badging

            def check_output(command, *, text):
                if command[0].name == "apksigner":
                    return SIGNER
                apk = command[-1]
                if apk in badging_by_build:
                    return badging_by_build[apk]
                return badging_by_name[apk.name]

            manifest = archive / "SHA256SUMS.txt"
            history = "\n".join(previous_entries) + "\n"
            manifest.write_text(history)
            with patch.object(preview, "DOWNLOADS", archive), \
                 patch.object(preview.subprocess, "check_output", side_effect=check_output):
                preview.audit_build(directory)
                self.assertEqual(align.call_args.args[0][-1], directory / "vr" / "app-vr-unsigned.apk")
                staging = directory / "stage"
                staged = preview.stage(directory, staging, signed_vr=directory / names[2])
                self.assertEqual([apk.name for apk in staged], list(names))
                self.assertEqual(manifest.read_text(), history)
                for apk in staged:
                    (archive / apk.name).write_bytes(apk.read_bytes())
                entries = (staging / "SHA256SUMS.txt").read_text().splitlines(keepends=True)
                manifest.write_text(history + "".join(entries))
                self.assertEqual(preview.candidates(directory), tuple(archive / name for name in names))
                self.assertEqual(preview.review(archive / names[2])["versionCode"], UNIFIED[1])

                vr = directory / "vr" / "app-vr-unsigned.apk"
                badging_by_build[vr] = badging_by_build[vr].replace(str(UNIFIED[1]), str(PREVIOUS[1]))
                with self.assertRaisesRegex(ValueError, "versionCode"):
                    preview.audit_build(directory)
                for invalid in (entries[:2], entries[:1] + entries[:0:-1]):
                    manifest.write_text(history + "".join(invalid))
                    with self.assertRaisesRegex(ValueError, "Manifest entry"):
                        preview.candidates(directory)

                badging_by_name[names[2]] = badging_by_name[names[2]].replace(str(UNIFIED[1]), str(PREVIOUS[1]))
                manifest.write_text(history + "".join(entries))
                with self.assertRaisesRegex(ValueError, "versionCode"):
                    preview.candidates(directory)

    @patch.object(preview, "verify_preview")
    def test_following_releases_require_all_three_previous_signed_apks(self, verify):
        variants = (preview.PHONE, preview.TV, preview.VR)
        old_version, old_code, _ = UNIFIED
        previous = [{"package": preview.PACKAGES[variant], "versionName": old_version, "versionCode": old_code}
                    for variant in variants]
        history = [f"digest  {preview.release_filename(old_version, old_code, variant)}" for variant in variants]
        current = [item | {"versionName": "1.12.0-006", "versionCode": old_code + 1} for item in previous]
        verify.side_effect = previous
        preview.check_history(current, history)
        self.assertEqual(verify.call_count, 3)
        verify.side_effect = previous[:2]
        with self.assertRaisesRegex(ValueError, "Previous signed VR APK required"):
            preview.check_history(current, history[:2])

    def test_quest_identity_checks_launcher_permissions_and_version(self):
        with TemporaryDirectory() as temp:
            apk, _, badging = write_candidate(Path(temp), UNIFIED, preview.VR)
            self.assertEqual(preview.identity(badging, apk.name)["package"], quest_package.VR_PACKAGE)
            install = f"uses-permission: name='{preview.INSTALL_PERMISSION}'\n"
            historical = badging.replace(install, "").replace("101100116", "2").replace("1.12.0-005", "1.12.0-002")
            self.assertEqual(preview.identity(historical, "Touch-VR-1.12.0-002.apk")["versionCode"], 2)
            with self.assertRaisesRegex(ValueError, "permissions"):
                preview.identity(historical + install, "Touch-VR-1.12.0-002.apk")
            for invalid in (badging.replace(install, ""), badging.replace(quest_package.PANEL, ""),
                            badging.replace("OPENXR_SYSTEM", "UNKNOWN"),
                            badging + "uses-permission: name='android.permission.READ_SMS'\n"):
                with self.subTest(badging=invalid), self.assertRaises(ValueError):
                    preview.identity(invalid, apk.name)
            with self.assertRaisesRegex(ValueError, "version"):
                preview.identity(badging, UNIFIED[2])

    @patch.object(quest_package.subprocess, "run")
    def test_quest_requires_native_libraries_and_current_license_and_privacy(self, align):
        with TemporaryDirectory() as temp:
            apk, _, _ = write_candidate(Path(temp), UNIFIED, preview.VR)
            with ZipFile(apk) as archive:
                entries = {name: archive.read(name) for name in archive.namelist()}
            tool = Path("zipalign")
            quest_package.verify_payload(apk, tool)
            align.assert_called_once_with([tool, "-c", "-P", "16", "4", apk], check=True,
                                          stdout=quest_package.subprocess.DEVNULL)
            for name, bad_bytes, error in (
                ("lib/x86_64/libopenxr_loader.so", b"bad native", "Invalid native library"),
                ("assets/licenses/tucaVR-MIT.txt", b"old notice", "Outdated notice"),
                ("assets/privacy-en.md", b"old policy", "Outdated notice"),
                ("assets/licenses/artifacts.json", b"[]", "Missing OpenXR license"),
            ):
                with self.subTest(name=name):
                    with ZipFile(apk, "w") as archive:
                        for file, value in (entries | {name: bad_bytes}).items():
                            archive.writestr(file, value)
                    with self.assertRaisesRegex(ValueError, error):
                        quest_package.verify_payload(apk, tool)

    @patch.object(preview, "verify_certificate")
    def test_quest_unsigned_comparison_checks_content_and_audits_added_v1_signing_metadata(self, verify):
        with TemporaryDirectory() as temp:
            directory = Path(temp)
            signed, _, _ = write_candidate(directory, UNIFIED, preview.VR)
            built, _, _, _ = preview.built_apk(directory, preview.VR)
            with ZipFile(signed, "a") as archive:
                archive.writestr("META-INF/MANIFEST.MF", "v1 manifest")
                archive.writestr("META-INF/TOUCH.RSA", "v1 signature block")
                archive.writestr("META-INF/TOUCH.SF", "v1 signature")
            preview.check_payload(built, signed, unsigned_vr=True)
            verify.assert_called_once_with(signed, "--min-sdk-version", "23", "--max-sdk-version", "23")
            with ZipFile(signed, "a") as archive:
                archive.writestr("assets/extra", "unexpected extra data")
            with self.assertRaisesRegex(ValueError, "assets/extra"):
                preview.check_payload(built, signed, unsigned_vr=True)

    @patch.object(preview.subprocess, "check_output")
    def test_build_tools_37_signer_formats(self, command):
        for prefix in ("V3.0 Signer:", "V1 Signer:", "Signer #1"):
            command.return_value = SIGNER.replace("Signer #1", prefix)
            preview.verify_certificate(Path(APK))
            command.return_value += SIGNER.replace("Signer #1", "V3.0 Signer:")
            with self.assertRaisesRegex(ValueError, "certificate changed"):
                preview.verify_certificate(Path(APK))

    @patch.object(Path, "read_bytes", return_value=b"fixture")
    @patch.object(preview.subprocess, "check_output")
    @patch.dict(preview.os.environ, ANDROID_HOME="/fake-sdk")
    def test_wrong_bytes_or_key_never_yield_a_report(self, command, _read):
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            preview.verify_preview(Path(APK), "0" * 64)
        command.assert_not_called()
        command.return_value = SIGNER.replace(preview.CERT, "1" * 64)
        with self.assertRaisesRegex(ValueError, "certificate changed"):
            preview.verify_preview(Path(APK), sha256(b"fixture").hexdigest())
        command.return_value = SIGNER + SIGNER.replace("#1", "#2")
        with self.assertRaisesRegex(ValueError, "certificate changed"):
            preview.verify_preview(Path(APK), sha256(b"fixture").hexdigest())


if __name__ == "__main__":
    unittest.main()
