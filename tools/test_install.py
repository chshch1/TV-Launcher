"""Offline regression tests: every adb call is a stub; no TV or network is used."""
import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).with_name('install.sh').resolve()


class InstallTest(unittest.TestCase):
    def run_install(self, failure='Success', status=0, patchwall='', sdk='30'):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            log = root / 'calls'
            adb = root / 'adb'
            adb.write_text('''#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$CALL_LOG"
case "$*" in
  devices) printf 'List of devices attached\\nexample.invalid:5555 device\\n' ;;
  connect*) echo connected ;;
  get-state) echo device ;;
  'shell getprop ro.build.version.sdk') echo "${SDK:-30}" ;;
  'shell getprop ro.build.version.release') echo 9 ;;
  install*) echo "$INSTALL_OUTPUT"; exit "$INSTALL_STATUS" ;;
  'shell pm path com.mitv.tvhome') [ -n "$PATCHWALL" ] && echo package:/system/app/tvhome.apk ;;
  'shell cmd package resolve-activity'*) echo com.csc.mitv/.MainActivity ;;
  'shell am start -W'*) echo 'Status: ok' ;;
  'shell pm grant '*|'shell appops set '*|'shell cmd package compile '*|'shell cmd role '*|'shell cmd package set-home-activity '*) ;;
  *) echo "unexpected adb: $*" >&2; exit 99 ;;
esac
''')
            adb.chmod(0o755)
            for name, command in [('sleep', 'exit 0'),
                                  ('curl', 'echo "unexpected network" >&2; exit 99')]:
                stub = root / name
                stub.write_text('#!/usr/bin/env bash\n' + command + '\n')
                stub.chmod(0o755)
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ['PATH'],
                       TV='example.invalid', APK_FILE=str(root / 'test.apk'),
                       CALL_LOG=str(log), INSTALL_OUTPUT=failure, INSTALL_STATUS=str(status),
                       STAY_CONNECTED='1', BUILD='0', KEEP_ADB='0', PATCHWALL=patchwall, SDK=sdk,
                       # No build tools: the test APK is not a real one for aapt2 to read.
                       ANDROID_HOME=str(root))
            result = subprocess.run(['bash', str(SCRIPT)], env=env,
                                    capture_output=True, text=True, timeout=10)
            return result, (log.read_text() if log.exists() else '')

    def test_nonzero_certificate_mismatch_reaches_explanation(self):
        result, calls = self.run_install('Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]', 1)
        self.assertEqual(result.returncode, 1)
        self.assertIn('signed with another key', result.stderr)
        self.assertNotIn('pm grant', calls)
        self.assertNotIn('uninstall', calls)

    def test_nonzero_inconsistent_certificate_reaches_explanation(self):
        result, _ = self.run_install('Failure [INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES]', 1)
        self.assertIn('signed with another key', result.stderr)

    def test_zero_exit_failure_is_still_rejected(self):
        result, calls = self.run_install('Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]', 0)
        self.assertEqual(result.returncode, 1)
        self.assertIn('signed with another key', result.stderr)
        self.assertNotIn('pm grant', calls)

    def test_generic_failure_reports_and_changes_nothing(self):
        result, calls = self.run_install('Failure [INSTALL_FAILED_INVALID_APK]', 7)
        self.assertEqual(result.returncode, 1)
        self.assertIn('INSTALL_FAILED_INVALID_APK', result.stderr)
        self.assertIn('nothing on the TV was changed', result.stderr)
        self.assertNotIn('pm grant', calls)
        self.assertNotIn('role add-role-holder', calls)

    def test_success_grants_and_becomes_home(self):
        result, calls = self.run_install('Success', 0)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('is the home screen', result.stdout)
        for call in ('shell pm grant com.csc.mitv android.permission.WRITE_SECURE_SETTINGS',
                     'shell appops set com.csc.mitv SYSTEM_ALERT_WINDOW allow',
                     'shell appops set com.csc.mitv REQUEST_INSTALL_PACKAGES allow',
                     'shell cmd package compile -m speed -f com.csc.mitv'):
            self.assertIn(call, calls)

    def test_no_guard_or_screensaver_left_behind(self):
        result, calls = self.run_install('Success', 0)
        self.assertEqual(result.returncode, 0, result.stderr)
        for gone in ('accessibility', 'enabled_notification_listeners', 'AerialDream',
                     'screensaver_components', 'setprop', 'boot_app'):
            self.assertNotIn(gone, calls)

    def test_patchwall_tv_keeps_its_home(self):
        # #848: PatchWall left outside the home stack crashed Xiaomi's power key.
        result, calls = self.run_install('Success', 0, patchwall='1')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn('role add-role-holder', calls)
        self.assertIn('PatchWall', result.stdout)
        self.assertIn('pm grant', calls)

    def test_old_android_is_refused_before_install(self):
        result, calls = self.run_install('Success', 0, sdk='19')
        self.assertEqual(result.returncode, 1)
        self.assertIn('5.0 or newer', result.stderr)
        self.assertNotIn('install', calls)

    def test_no_flavor_argument(self):
        # There is one build now: a leftover "guard" argument must not be accepted.
        result, calls = self.run_install('Success', 0)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('shell pm grant com.csc.mitv android.permission.WRITE_SECURE_SETTINGS', calls)


if __name__ == '__main__':
    unittest.main()