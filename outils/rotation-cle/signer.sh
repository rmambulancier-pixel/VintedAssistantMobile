#!/usr/bin/env bash
# Signe un APK avec la nouvelle clé d'Étal, en prouvant qu'elle succède à l'ancienne (lignée de signature).
# Procédure complète : docs/rotation-cle.md. Ce script ne crée aucune clé et n'écrit rien dans le dépôt.
#
#   signer.sh lignee               crée la lignée ancienne clé -> nouvelle clé (une seule fois)
#   signer.sh signer IN.apk OUT.apk  signe, puis contrôle le résultat
#
# Variables : NOUVELLE_CLE (fichier .jks), NOUVEAU_MDP (mot de passe), LIGNEE (fichier de lignée),
# NOUVEL_ALIAS (défaut : etal). ANCIENNE_CLE, ANCIEN_MDP, ANCIEN_ALIAS : par défaut, la clé versionnée d'Étal.
set -euo pipefail

DEPOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd -P)"
APKSIGNER="${APKSIGNER:-apksigner}"
ANCIENNE_CLE="${ANCIENNE_CLE:-$DEPOT/app/keystore/debug.keystore}"
ANCIEN_ALIAS="${ANCIEN_ALIAS:-androiddebugkey}"
export ANCIEN_MDP="${ANCIEN_MDP:-android}"
NOUVEL_ALIAS="${NOUVEL_ALIAS:-etal}"

arret() { echo "ARRÊT : $*" >&2; exit 1; }
hors_depot() {
  local dossier; dossier="$(cd "$(dirname "$1")" && pwd -P)" || arret "dossier introuvable pour $1"
  case "$dossier/" in "$DEPOT"/*) arret "$2 doit rester hors du dépôt";; esac
}
empreinte() { # fichier, alias, nom de la variable du mot de passe
  keytool -exportcert -keystore "$1" -alias "$2" -storepass:env "$3" 2>/dev/null | sha256sum | cut -d' ' -f1
}

: "${NOUVELLE_CLE:?chemin de la nouvelle clé}" "${NOUVEAU_MDP:?mot de passe de la nouvelle clé}" "${LIGNEE:?chemin de la lignée}"
export NOUVEAU_MDP
[ -f "$NOUVELLE_CLE" ] || arret "nouvelle clé introuvable"
hors_depot "$NOUVELLE_CLE" "la nouvelle clé"
hors_depot "$LIGNEE" "la lignée"
ANCIENNE="$(empreinte "$ANCIENNE_CLE" "$ANCIEN_ALIAS" ANCIEN_MDP)" || arret "ancienne clé illisible"
NOUVELLE="$(empreinte "$NOUVELLE_CLE" "$NOUVEL_ALIAS" NOUVEAU_MDP)" || arret "nouvelle clé illisible (mot de passe ou alias)"
[ "$ANCIENNE" != "$NOUVELLE" ] || arret "les deux clés sont identiques"

case "${1:-}" in
  lignee)
    [ ! -e "$LIGNEE" ] || arret "la lignée existe déjà, elle ne se refait pas"
    # rollback reste à false : un APK signé par l'ancienne clé, publique, ne pourra plus remplacer Étal.
    "$APKSIGNER" rotate --out "$LIGNEE" \
      --old-signer --ks "$ANCIENNE_CLE" --ks-key-alias "$ANCIEN_ALIAS" --ks-pass env:ANCIEN_MDP \
      --set-installed-data true --set-shared-uid true --set-permission true --set-rollback false --set-auth true \
      --new-signer --ks "$NOUVELLE_CLE" --ks-key-alias "$NOUVEL_ALIAS" --ks-pass env:NOUVEAU_MDP
    echo "Lignée créée."
    ;;
  signer)
    ENTREE="${2:?APK à signer}"; SORTIE="${3:?APK signé}"
    [ -f "$LIGNEE" ] || arret "lignée introuvable : lancer d'abord « lignee »"
    [ ! -e "$SORTIE" ] || arret "$SORTIE existe déjà"
    TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
    # L'ancienne clé signe encore l'APK pour les Android qui ne connaissent pas la lignée.
    "$APKSIGNER" sign --lineage "$LIGNEE" --v4-signing-enabled false --out "$TMP/signe.apk" \
      --ks "$ANCIENNE_CLE" --ks-key-alias "$ANCIEN_ALIAS" --ks-pass env:ANCIEN_MDP \
      --next-signer --ks "$NOUVELLE_CLE" --ks-key-alias "$NOUVEL_ALIAS" --ks-pass env:NOUVEAU_MDP \
      "$ENTREE"
    "$APKSIGNER" verify "$TMP/signe.apk" || arret "signature invalide"
    # À partir d'Android 13, le signataire doit être la nouvelle clé.
    "$APKSIGNER" verify --min-sdk-version 33 --print-certs "$TMP/signe.apk" | grep -i 'certificate SHA-256' | grep -qi "$NOUVELLE" \
      || arret "la nouvelle clé n'est pas le signataire"
    # La lignée contenue dans l'APK doit porter les deux clés, l'ancienne d'abord et sans droit de retour.
    "$APKSIGNER" lineage --in "$TMP/signe.apk" --print-certs > "$TMP/lignee.txt"
    [ "$(grep -i 'certificate SHA-256' "$TMP/lignee.txt" | grep -oiE '[0-9a-f]{64}' | tr 'A-F' 'a-f' | tr '\n' ' ')" = "$ANCIENNE $NOUVELLE " ] \
      || arret "lignée inattendue dans l'APK"
    [ "$(grep -i 'rollback' "$TMP/lignee.txt" | head -1 | grep -oiE 'true|false')" = "false" ] || arret "droit de retour accordé à l'ancienne clé"
    mv "$TMP/signe.apk" "$SORTIE"
    echo "Signé. Certificat actuel : $NOUVELLE"
    echo "Ancien certificat, gardé dans la lignée : $ANCIENNE"
    echo "SHA-256 de l'APK : $(sha256sum "$SORTIE" | cut -d' ' -f1)"
    ;;
  *) arret "commande attendue : lignee ou signer" ;;
esac
