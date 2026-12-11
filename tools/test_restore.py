"""Offline restore regression tests; every adb call is a stub, with no TV or network."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(os.environ.get('RESTORE_SCRIPT', Path(__file__).with_name('restore.sh'))).resolve()


class RestoreTest(unittest.TestCase):
    def run_restore(self, patchwall='1', arg=None):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            log = root / 'calls'
            adb = root / 'adb'
            adb.write_text('''#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$CALL_LOG"
case "$*" in
  connect*) echo connected ;;
  'shell pm path com.mitv.tvhome') [ -n "$PATCHWALL" ] && echo package:/system/app/tvhome.apk ;;
  'shell pm path com.csc.mitv') echo package:/data/app/base.apk ;;
  uninstall*) ;;
  'shell cmd package resolve-activity '*) echo org.example/.Home ;;
  'shell cmd role remove-role-holder '*|'shell cmd package set-home-activity '*|'shell pm revoke '*|\
  'shell appops set '*|'shell am force-stop '*|'shell input keyevent KEYCODE_HOME') ;;
  *) echo "unexpected adb: $*" >&2; exit 99 ;;
esac
''')
            adb.chmod(0o755)
            env = dict(os.environ, PATH=str(root) + os.pathsep + os.environ['PATH'],
                       TV='example.invalid', CALL_LOG=str(log), PATCHWALL=patchwall)
            for name in ('SHELLOPTS', 'BASHOPTS', 'BASH_ENV', 'POSIXLY_CORRECT'):
                env.pop(name, None)
            cmd = ['bash', str(SCRIPT)] + ([arg] if arg else [])
            result = subprocess.run(cmd, env=env, capture_output=True, text=True, timeout=10)
            return result, log.read_text().splitlines()

    def assert_restored(self, result, calls):
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('shell cmd role remove-role-holder --user 0 android.app.role.HOME com.csc.mitv', calls)
        self.assertIn('shell pm revoke com.csc.mitv android.permission.WRITE_SECURE_SETTINGS', calls)
        self.assertIn('shell am force-stop com.csc.mitv', calls)
        self.assertIn('shell input keyevent KEYCODE_HOME', calls)
        self.assertIn('Home now: org.example/.Home', result.stdout)
        self.assertNotIn('unexpected adb:', result.stderr)
        self.assertFalse(any(call.startswith('uninstall ') for call in calls))

    def test_home_goes_back_and_nothing_is_uninstalled(self):
        result, calls = self.run_restore()
        self.assert_restored(result, calls)
        self.assertIn('shell cmd package set-home-activity --user 0 com.mitv.tvhome/.MainActivityUserMode', calls)
        self.assertIn('Home is PatchWall again', result.stdout)

    def test_uninstall_flag_removes_the_app(self):
        result, calls = self.run_restore(arg='--uninstall')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('uninstall com.csc.mitv', calls)

    def test_non_xiaomi_tv_is_not_touched_beyond_the_role(self):
        result, calls = self.run_restore(patchwall='')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(any('set-home-activity' in call for call in calls))

    def test_no_guard_leftovers_are_handled(self):
        result, calls = self.run_restore()
        self.assert_restored(result, calls)
        for gone in ('accessibility', 'notification', 'screensaver', 'setprop', 'broadcast'):
            self.assertFalse(any(gone in call for call in calls), gone)


if __name__ == '__main__':
    unittest.main()