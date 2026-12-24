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

# Restore Increment 1A native workspace and preview bridge sources after legacy payload decode.
java_root = root / "android/android/app/src/main/java/com/wskbuild/mydeepseek"
for name in ["WorkspacePlugin.java", "WorkspaceJavascriptBridge.java", "WorkspacePreviewHandler.java", "WorkspaceDrawer.java"]:
    source = root / "scripts/patches" / name
    target = java_root / name
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)
asset_root = root / "android/android/app/src/main/assets"
asset_root.mkdir(parents=True, exist_ok=True)
shutil.copyfile(root / "scripts/patches/workspace-bridge.js", asset_root / "workspace-bridge.js")

# Increment 1B: native web provider, bounded agent runtime, and native Agent panel.
gateway_root = java_root / "gateway"
gateway_root.mkdir(parents=True, exist_ok=True)
for name in ["LocalGatewayService.java", "DeepSeekHashV1.java", "DeepSeekStreamParser.java",
             "DeepSeekWebClient.java", "AgentRuntime.java", "AgentTools.java", "AgentPanelView.java"]:
    source = root / "scripts/patches" / name
    if not source.exists():
        raise SystemExit("Missing Increment 1B source: " + str(source))
    shutil.copyfile(source, gateway_root / name)
skills_target = asset_root / "skills"
skills_target.mkdir(parents=True, exist_ok=True)
for skills_source in [root / "scripts/patches/skills", root / "assets/skills"]:
    if not skills_source.exists():
        continue
    for source in sorted(skills_source.glob("*.md")):
        if source.is_file():
            shutil.copyfile(source, skills_target / source.name)
manifest = root / "assets/skills/index.json"
if manifest.exists():
    shutil.copyfile(manifest, skills_target / manifest.name)
for required in ["brainstorming.md", "writing-plans.md", "systematic-debugging.md", "tdd.md",
                 "code-review.md", "verification.md", "research.md", "grill-me.md", "to-spec.md"]:
    if not (skills_target / required).is_file():
        raise SystemExit("Missing Phase 1D skill pack: " + required)
# The legacy payload contains older mobile entry files; restore Increment 1A web UI last.
shutil.copyfile(root / "scripts/patches/mobile.tsx", root / "web/src/entries/mobile.tsx")
shutil.copyfile(root / "scripts/patches/WorkspaceStudio.tsx", root / "web/src/components/WorkspaceStudio.tsx")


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
