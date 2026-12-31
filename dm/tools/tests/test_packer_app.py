#!/usr/bin/env python3
# NX Packer (dm/mac/packer) looks for the checkout it is in by walking up from its own bundle. Out of a checkout, in /Applications for one,
# that walk has to end: 0.1.0 went round for ever there and never showed its window. Only an app bundle's own URL does it, so this runs one.
# Its updater runs here on made-up releases: which one it takes, and that a whole one, and only that, takes the app's place.
import hashlib
import json
from pathlib import Path
import plistlib
import shutil
import subprocess
import sys
import tempfile
import unittest

REPO = Path(__file__).resolve().parents[3]
SOURCE = REPO / 'dm/mac/packer/Sources/BuildSession.swift'
UPDATES = [SOURCE, REPO / 'dm/mac/packer/Sources/Updates.swift', REPO / 'dm/joypad/Sources/UI/WiiStyle.swift']
MAIN = 'import Foundation\nprint(BuildTools.checkout(containing: Bundle.main.bundleURL)?.path ?? "none")\n'

UPDATE_MAIN = '''import Foundation
let a = CommandLine.arguments, folder = URL(fileURLWithPath: a[1])
func end(_ text: String) -> Never { print(text); UserDefaults.standard.removePersistentDomain(forName: "packer-update-probe"); exit(0) }
MainActor.assumeIsolated {
    let updates = Updates(version: a[2], app: folder.appending(path: "Applications/NX Packer.app")) { url, _ in
        let name = url == Updates.releases ? "list.json" : url.lastPathComponent
        let copy = folder.appending(path: UUID().uuidString)
        try FileManager.default.copyItem(at: folder.appending(path: name), to: copy)
        return copy
    }
    updates.look()
    _ = Task {
        while true {
            try await Task.sleep(for: .milliseconds(20))
            switch updates.state {
            case .current: end("current")
            case let .failed(message, _): end("failed: " + message)
            case let .found(release):
                updates.install(release, checkout: URL(fileURLWithPath: a[3])) { _ in
                    end("installed \\(release.version), source " + (UserDefaults.standard.string(forKey: "checkoutPath").map { URL(fileURLWithPath: $0).lastPathComponent } ?? "as it was"))
                }
            default: break
            }
        }
    }
    RunLoop.main.run()
}
'''


def bundle(at, version, exe):
    (at / 'Contents/MacOS').mkdir(parents=True)
    (at / 'Contents/Info.plist').write_bytes(plistlib.dumps({'CFBundleExecutable': 'NX Packer', 'CFBundleIdentifier': 'org.nxnative.packer',
                                                              'CFBundlePackageType': 'APPL', 'CFBundleShortVersionString': version}))
    shutil.copy(exe, at / 'Contents/MacOS/NX Packer')
    subprocess.run(['codesign', '--force', '--sign', '-', at], check=True, capture_output=True)


def entry(version, digest='0' * 64, size=1, tag='nx-packer-v', **more):
    name = f'NX-Packer-{version}-macOS-arm64.dmg'
    return {'tag_name': tag + version, 'draft': False, 'prerelease': False, 'assets': [{
        'name': name, 'size': size, 'digest': 'sha256:' + digest,
        'browser_download_url': f'https://github.com/Manuekle/nxnative/releases/download/{tag}{version}/{name}'}], **more}


@unittest.skipUnless(sys.platform == 'darwin' and shutil.which('swiftc'), 'needs a Mac with swiftc')
class PackerCheckout(unittest.TestCase):
    def test_the_walk_up_from_the_app_ends(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d).resolve()
            (root / 'main.swift').write_text(MAIN)
            contents = root / 'checkout/build/Probe.app/Contents'
            (contents / 'MacOS').mkdir(parents=True)
            (contents / 'Info.plist').write_bytes(plistlib.dumps(
                {'CFBundleExecutable': 'Probe', 'CFBundleIdentifier': 'org.nxnative.packer.probe', 'CFBundlePackageType': 'APPL'}))
            exe = contents / 'MacOS/Probe'
            subprocess.run(['swiftc', '-swift-version', '5', '-o', exe, root / 'main.swift', SOURCE], check=True)

            def found():
                return subprocess.run([exe], check=True, capture_output=True, text=True, timeout=20).stdout.strip()
            self.assertEqual(found(), 'none')
            (root / 'checkout/scripts').mkdir()
            (root / 'checkout/scripts/build_ipa_from_nsp.py').touch()
            self.assertTrue(Path(found()).samefile(root / 'checkout'))


@unittest.skipUnless(sys.platform == 'darwin' and shutil.which('swiftc'), 'needs a Mac with swiftc')
class PackerUpdate(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.kept = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.kept.cleanup)
        cls.addClassCleanup(subprocess.run, ['defaults', 'delete', 'packer-update-probe'], capture_output=True)   # the folder it chose
        root = Path(cls.kept.name).resolve()
        (root / 'main.swift').write_text(UPDATE_MAIN)
        cls.exe = root / 'packer-update-probe'
        subprocess.run(['swiftc', '-swift-version', '5', '-o', cls.exe, root / 'main.swift', *UPDATES], check=True)
        bundle(root / 'image/NX Packer.app', '0.1.10', cls.exe)
        cls.image = root / 'NX-Packer-0.1.10-macOS-arm64.dmg'
        subprocess.run(['hdiutil', 'create', '-quiet', '-srcfolder', root / 'image', '-fs', 'HFS+', '-format', 'UDZO', cls.image], check=True)
        (root / 'zip/nxnative-nx-packer-v0.1.10/scripts').mkdir(parents=True)
        (root / 'zip/nxnative-nx-packer-v0.1.10/scripts/build_ipa_from_nsp.py').write_text('# 0.1.10')
        cls.zip = root / 'nx-packer-v0.1.10.zip'
        subprocess.run(['ditto', '-c', '-k', root / 'zip', cls.zip], check=True)

    def update(self, releases, version='0.1.9', git=False):
        """What the updater says, the version that is in Applications then and what is beside the checkout."""
        with tempfile.TemporaryDirectory() as d:
            root = Path(d).resolve()
            bundle(root / 'Applications/NX Packer.app', version, self.exe)
            old = root / 'games/nxnative-old'
            (old / 'scripts').mkdir(parents=True)
            (old / 'scripts/build_ipa_from_nsp.py').touch()
            if git: (old / '.git').write_text('gitdir: elsewhere')
            for f in (self.image, self.zip): shutil.copy(f, root)
            (root / 'list.json').write_text(json.dumps(releases))
            said = subprocess.run([self.exe, root, version, old], check=True, capture_output=True, text=True, timeout=60).stdout.strip()
            info = plistlib.loads((root / 'Applications/NX Packer.app/Contents/Info.plist').read_bytes())
            self.assertEqual([p.name for p in (root / 'Applications').iterdir()], ['NX Packer.app'])
            return said, info['CFBundleShortVersionString'], sorted(p.name for p in (root / 'games').iterdir())

    def whole(self):
        data = self.image.read_bytes()
        return entry('0.1.10', hashlib.sha256(data).hexdigest(), len(data))

    def test_takes_the_newest_whole_one_with_its_source(self):
        others = [entry('0.9.0', draft=True), entry('0.9.1', prerelease=True), entry('0.9.2', tag='nx-pad-v'), {**entry('0.9.3'), 'assets': []}]
        self.assertEqual(self.update([entry('0.1.2'), *others, self.whole()]),
                         ('installed 0.1.10, source nxnative-nx-packer-v0.1.10', '0.1.10', ['nxnative-nx-packer-v0.1.10', 'nxnative-old']))

    def test_leaves_a_git_checkout_alone(self):
        self.assertEqual(self.update([self.whole()], git=True), ('installed 0.1.10, source as it was', '0.1.10', ['nxnative-old']))

    def test_the_latest_version_stays(self):
        self.assertEqual(self.update([self.whole(), entry('0.1.2')], version='0.1.10'), ('current', '0.1.10', ['nxnative-old']))

    def test_a_damaged_download_changes_nothing(self):
        self.assertEqual(self.update([{**self.whole(), 'assets': entry('0.1.10', '1' * 64, self.image.stat().st_size)['assets']}]),
                         ('failed: The download did not arrive whole.', '0.1.9', ['nxnative-old']))


@unittest.skipUnless(sys.platform == 'darwin' and shutil.which('swiftc'), 'needs a Mac with swiftc')
class PackerWords(unittest.TestCase):
    def spanish(self, table):
        strings = json.loads((REPO / f'dm/mac/packer/Resources/{table}.xcstrings').read_text(encoding='utf-8'))['strings']
        for key, entry in strings.items():
            if entry.get('shouldTranslate', True):
                self.assertTrue(entry['localizations']['es']['stringUnit']['value'].strip(), key)
        return strings

    def test_every_text_has_its_spanish(self):
        # the keys as the compiler finds them, so that a number's format counts too
        with tempfile.TemporaryDirectory() as d:
            subprocess.run(['swiftc', '-swift-version', '5', '-parse-as-library', '-module-name', 'Packer', '-emit-localized-strings', '-emit-localized-strings-path', d,
                            '-c', *(REPO / 'dm/mac/packer/Sources').glob('*.swift'), UPDATES[-1]], check=True, cwd=d)
            used = {e['key'] for f in Path(d).glob('*.stringsdata') for e in json.loads(f.read_text())['tables'].get('Localizable', [])}
        self.assertGreater(len(used), 50)
        self.assertEqual(used, set(self.spanish('Localizable')))

    def test_stage_names_are_the_scripts(self):
        script = (REPO / 'scripts/build_ipa_from_nsp.py').read_text(encoding='utf-8')
        for key in self.spanish('Stages'):
            with self.subTest(key=key):
                self.assertTrue(all(part in script for part in key.split('%@')), key)


if __name__ == '__main__':
    unittest.main()
