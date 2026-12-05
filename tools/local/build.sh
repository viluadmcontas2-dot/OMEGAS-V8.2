#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SDK="${HOME}/android-sdk"
JAVA_BIN="$(command -v java || true)"
DEBUG_KEYSTORE="${HOME}/.android/debug.keystore"
SYNC_MARKER="${ROOT}/.gradle/local-build-sync-ok"

usage() {
  printf 'Uso: %s [--offline|--sync]\n' "$0"
  printf '  padrão: primeiro build online; depois offline após sucesso.\n'
}

MODE=auto
case "${1:-}" in
  "") ;;
  --offline) MODE=offline ;;
  --sync) MODE=sync ;;
  -h|--help) usage; exit 0 ;;
  *) usage >&2; exit 2 ;;
esac

if [[ ! -f "${ROOT}/gradlew" ]]; then
  echo "ERRO: gradlew não encontrado em ${ROOT}" >&2
  exit 1
fi
if [[ ! -d "${SDK}" ]]; then
  echo "ERRO: Android SDK não encontrado: ${SDK}" >&2
  exit 1
fi
if [[ -z "${JAVA_BIN}" ]]; then
  echo "ERRO: Java não encontrado no PATH (necessário Java 21)." >&2
  exit 1
fi
JAVA_VERSION="$("${JAVA_BIN}" -version 2>&1 | awk -F '"' '/version/ { print $2; exit }')"
if [[ "${JAVA_VERSION%%.*}" != 21 ]]; then
  echo "ERRO: Java 21 é necessário; encontrado: ${JAVA_VERSION:-desconhecido}" >&2
  exit 1
fi
if [[ ! -f "${DEBUG_KEYSTORE}" ]]; then
  echo "ERRO: keystore debug local ausente: ${DEBUG_KEYSTORE}; não será criada nem alterada." >&2
  exit 1
fi

AAPT2="${SDK}/build-tools/35.0.0/aapt2"
if [[ ! -x "${AAPT2}" ]]; then
  AAPT2="$(command -v aapt2 || true)"
fi
if [[ -z "${AAPT2}" || ! -x "${AAPT2}" ]]; then
  echo "ERRO: aapt2 não encontrado no SDK 35.0.0 nem no PATH." >&2
  exit 1
fi

LOCAL_PROPERTIES="${ROOT}/local.properties"
SDK_LINE="sdk.dir=${SDK}"
if [[ -e "${LOCAL_PROPERTIES}" ]]; then
  if ! grep -Fqx "${SDK_LINE}" "${LOCAL_PROPERTIES}"; then
    echo "ERRO: ${LOCAL_PROPERTIES} já existe com outro sdk.dir; preservado sem alteração." >&2
    exit 1
  fi
else
  printf '%s\n' "${SDK_LINE}" > "${LOCAL_PROPERTIES}"
fi

export ANDROID_HOME="${SDK}"
export ANDROID_SDK_ROOT="${SDK}"
export JAVA_HOME="$(cd "$(dirname "$(dirname "${JAVA_BIN}")")" && pwd -P)"

GRADLE_ARGS=(--no-daemon -Pandroid.aapt2FromMavenOverride="${AAPT2}" -PomegasAbis=arm64-v8a :app:assembleDebug)
case "${MODE}" in
  offline) GRADLE_ARGS+=(--offline) ;;
  sync) ;;
  auto)
    if [[ -f "${SYNC_MARKER}" ]]; then
      GRADLE_ARGS+=(--offline)
    fi
    ;;
esac

if [[ " ${GRADLE_ARGS[*]} " == *" --offline "* ]]; then
  echo "Gradle: offline (dependências já sincronizadas)."
else
  echo "Gradle: online (primeiro sync ou --sync explícito)."
fi
echo "Java: ${JAVA_VERSION}; ANDROID_HOME=${ANDROID_HOME}; aapt2=${AAPT2}; ABIs=arm64-v8a"

START="$(python3 -c 'import time; print(time.monotonic())')"
set +e
sh "${ROOT}/gradlew" "${GRADLE_ARGS[@]}"
RESULT=$?
set -e
END="$(python3 -c 'import time; print(time.monotonic())')"
ELAPSED="$(python3 -c 'import sys; print(f"{float(sys.argv[2])-float(sys.argv[1]):.1f}")' "${START}" "${END}")"
printf 'Tempo decorrido: %s s\n' "${ELAPSED}"
if [[ "${RESULT}" -ne 0 ]]; then
  echo "Build falhou (código ${RESULT}); marcador de sync não atualizado." >&2
  exit "${RESULT}"
fi

mkdir -p "$(dirname "${SYNC_MARKER}")"
printf 'ok %s\n' "${ELAPSED}" > "${SYNC_MARKER}"
APK="${ROOT}/app/build/outputs/apk/debug/app-debug.apk"
if [[ ! -s "${APK}" ]]; then
  echo "ERRO: Gradle terminou sem gerar ${APK}" >&2
  exit 1
fi
printf 'APK: %s (%s bytes)\n' "${APK}" "$(wc -c < "${APK}" | tr -d ' ')"
if command -v sha256sum >/dev/null 2>&1; then
  sha256sum "${APK}"
fi
