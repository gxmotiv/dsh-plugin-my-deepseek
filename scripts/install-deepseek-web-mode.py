import pathlib
import shutil

root = pathlib.Path(".")
patches = root / "scripts" / "patches"
target = root / "android/android/app/src/main/java/com/wskbuild/mydeepseek/MainActivity.java"
target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(patches / "MainActivity.java", target)

# Restore the encrypted session-header vault after the legacy gateway payload is decoded.
vault_source = root / "scripts/patches/auth/DeepSeekUserTokenVault.java"
vault_target = root / "android/android/app/src/main/java/com/wskbuild/mydeepseek/auth/DeepSeekUserTokenVault.java"
vault_target.parent.mkdir(parents=True, exist_ok=True)
shutil.copyfile(vault_source, vault_target)

for relative in [
    "android/android/app/src/main/java/com/wskbuild/mydeepseek/DeepSeekWebProxy.java",
    "android/android/app/src/main/java/com/wskbuild/mydeepseek/EncryptedDeepSeekCookieJar.java",
]:
    path = root / relative
    if path.exists():
        path.unlink()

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
print("Installed direct DeepSeek WebView mode; removed the reverse proxy and encrypted proxy cookie jar.")
