#!/usr/bin/env bash
# Run once on the owner's computer with GitHub CLI signed in.
set -euo pipefail
umask 077
repo=DKurocl/books
for tool in gh keytool openssl base64; do
  command -v "$tool" >/dev/null || { echo "Missing $tool" >&2; exit 1; }
done
gh auth status >/dev/null
secrets=$(gh secret list -R "$repo" --app actions --json name --jq '.[].name')
if [[ "$secrets" == *OWNER_KEYSTORE_B64* ]]; then
  echo 'The signing key is already configured.' >&2
  exit 1
fi
releases=$(gh release list -R "$repo" --limit 1 --json tagName --jq '.[].tagName')
if [[ -n "$releases" ]]; then
  echo 'An existing release needs its original signing key.' >&2
  exit 1
fi

backup="${XDG_DATA_HOME:-$HOME/.local/share}/dkurocl/books-signing"
mkdir -p "$backup"
store="$backup/books.p12"
password_file="$backup/password"
alias=books
if [[ ! -e "$store" && ! -e "$password_file" ]]; then
  openssl rand -hex 32 > "$password_file"
  keytool -genkeypair -keystore "$store" -storetype PKCS12 -alias "$alias" \
    -storepass:file "$password_file" -keypass:file "$password_file" \
    -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Books, O=DKurocl'
fi
# Validate the backup before uploading anything. Retries reuse exactly this key.
keytool -list -keystore "$store" -storepass:file "$password_file" -alias "$alias" >/dev/null
tr -d '\r\n' < "$password_file" | gh secret set OWNER_KEYSTORE_PASSWORD -R "$repo"
tr -d '\r\n' < "$password_file" | gh secret set OWNER_KEY_PASSWORD -R "$repo"
printf '%s' "$alias" | gh secret set OWNER_KEY_ALIAS -R "$repo"
base64 < "$store" | gh secret set OWNER_KEYSTORE_B64 -R "$repo"
printf 'Keep a private backup of %s.\n' "$backup"
gh workflow run release.yml -R "$repo" --ref main
