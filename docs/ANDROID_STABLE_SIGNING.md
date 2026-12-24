# Stable Android APK signing

The installer workflow signs every debug APK with the same private JKS keystore. Keep the keystore private and back it up somewhere secure. Never commit it.

## Create the keystore once on Android (Termux)

Install Termux from its official F-Droid/GitHub distribution, then run:

```sh
pkg update
pkg install openjdk-21 coreutils
read -s -p "New keystore password: " STOREPASS; echo
read -s -p "New key password: " KEYPASS; echo
keytool -genkeypair -v -keystore deepseek-stable.jks -storetype JKS -alias deepseek -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=DeepSeek Hybrid, OU=Android, O=Personal, C=IN" -storepass "$STOREPASS" -keypass "$KEYPASS"
base64 deepseek-stable.jks | tr -d '\n'
```

Copy the complete Base64 output. Keep the two passwords and alias `deepseek`; do not lose them. The Base64 string is the private signing key encoded as text.

## Add four GitHub Actions repository secrets

Open the repository on GitHub → **Settings** → **Secrets and variables** → **Actions** → **New repository secret**. Add:

| Secret name | Value |
|---|---|
| `KEYSTORE_BASE64` | Complete Base64 output from the command above |
| `KEYSTORE_PASSWORD` | The keystore password you entered |
| `KEY_ALIAS` | `deepseek` |
| `KEY_PASSWORD` | The key password you entered |

Do not put the passwords in workflow files, commits, issues, or chat.

## Install/update behavior

- The current APK was signed with a temporary GitHub Actions debug key. **Uninstall that current app once** before installing the first APK signed with this stable keystore.
- Every subsequent APK built by this workflow uses the same key and can update the installed app in place.
- The package remains `com.wskbuild.mydeepseek`.
- CI sets `versionCode` to the installer workflow's monotonically increasing GitHub Actions run number and verifies it in the APK.
- The workflow fails before Gradle if any of the four secrets is missing, and verifies the APK signature before uploading it.

Back up `deepseek-stable.jks`, both passwords, and the alias. If the keystore is lost, a differently signed APK cannot update the installed app.
