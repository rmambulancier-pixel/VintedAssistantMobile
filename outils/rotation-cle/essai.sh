#!/usr/bin/env bash
# Répétition de la rotation avec deux clés jetables et une application vide (fr.vintedassistant.essai).
# Ne touche ni à Étal ni à sa clé. Les quatre APK peuvent être installés dans l'ordre sur le téléphone :
# 1, 2 et 3 s'installent l'un sur l'autre ; le 4, signé par l'ancienne clé seule, doit être refusé.
#
#   ANDROID_JAR=…/platforms/android-37/android.jar essai.sh DOSSIER_VIDE
set -euo pipefail
ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
AAPT2="${AAPT2:-aapt2}"; APKSIGNER="${APKSIGNER:-apksigner}"; ZIPALIGN="${ZIPALIGN:-zipalign}"
: "${ANDROID_JAR:?chemin de android.jar}"
S="${1:?dossier de sortie}"; mkdir -p "$S"; S="$(cd "$S" && pwd -P)"
[ -z "$(ls -A "$S")" ] || { echo "Le dossier doit être vide" >&2; exit 1; }
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT

export ANCIEN_MDP=essai-jetable NOUVEAU_MDP=essai-jetable-2 ANCIEN_ALIAS=ancienne NOUVEL_ALIAS=nouvelle
export ANCIENNE_CLE="$T/ancienne.jks" NOUVELLE_CLE="$T/nouvelle.jks" LIGNEE="$T/lignee" APKSIGNER
keytool -genkeypair -keystore "$ANCIENNE_CLE" -storepass:env ANCIEN_MDP -alias ancienne -keyalg RSA -keysize 2048 -validity 3650 -dname CN=EssaiAncienne 2>/dev/null
keytool -genkeypair -keystore "$NOUVELLE_CLE" -storepass:env NOUVEAU_MDP -alias nouvelle -keyalg RSA -keysize 4096 -validity 3650 -dname CN=EssaiNouvelle 2>/dev/null

nu() { # version : APK vide, non signé
  cat > "$T/AndroidManifest.xml" <<XML
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="fr.vintedassistant.essai"
    android:versionCode="$1" android:versionName="essai $1">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
  <application android:label="Essai de clé" android:hasCode="false" />
</manifest>
XML
  "$AAPT2" link -o "$T/brut.apk" -I "$ANDROID_JAR" --manifest "$T/AndroidManifest.xml"
  "$ZIPALIGN" -f 4 "$T/brut.apk" "$T/nu$1.apk"
}
ancienne() { "$APKSIGNER" sign --v4-signing-enabled false --ks "$ANCIENNE_CLE" --ks-pass env:ANCIEN_MDP --out "$2" "$1"; }

for v in 1 2 3 4; do nu $v; done
ancienne "$T/nu1.apk" "$S/essai-1-ancienne-cle.apk"
"$ICI/signer.sh" lignee
"$ICI/signer.sh" signer "$T/nu2.apk" "$S/essai-2-cle-tournee.apk"
"$ICI/signer.sh" signer "$T/nu3.apk" "$S/essai-3-cle-tournee.apk"
ancienne "$T/nu4.apk" "$S/essai-4-a-refuser.apk"

# Garde-fous : aucune clé dans le dépôt, aucune lignée refaite.
if NOUVELLE_CLE="$ICI/../../app/keystore/debug.keystore" "$ICI/signer.sh" signer "$T/nu2.apk" "$T/x.apk" 2>/dev/null; then echo "ÉCHEC : clé dans le dépôt acceptée" >&2; exit 1; fi
if "$ICI/signer.sh" lignee 2>/dev/null; then echo "ÉCHEC : lignée refaite" >&2; exit 1; fi
echo "Répétition réussie, clés jetables effacées. APK d'essai dans $S"
