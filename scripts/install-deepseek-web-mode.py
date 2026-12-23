import pathlib
import shutil

root = pathlib.Path(".")
patches = root / "scripts" / "patches"
for source, target in [
    (patches / "MainActivity.java", root / "android/android/app/src/main/java/com/wskbuild/mydeepseek/MainActivity.java"),
    (patches / "AccountField.tsx", root / "web/src/components/AccountField.tsx"),
]:
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)

settings = root / "vendor/chat-demo-src/components/settings/SettingsDialog.tsx"
text = settings.read_text()
lines = text.splitlines()
seen = False
clean = []
for line in lines:
    if line == "import { ProviderSettings } from '../../../../web/src/components/ProviderSettings.js'":
        if seen:
            continue
        seen = True
    clean.append(line)
settings.write_text("\n".join(clean) + "\n")
print("Installed DeepSeek Web/Local mode switch and removed the DSH OAuth settings row.")
