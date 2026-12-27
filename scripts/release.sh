#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
VERSION_FILE="${REPO_ROOT}/version.json"

usage() {
  cat <<'EOF'
Usage:
  ./scripts/release.sh <patch|minor|major|X.Y.Z> [options]

Arguments:
  patch | minor | major   Bump SemVer version and increment build by 1
  X.Y.Z                   Set explicit SemVer version and increment build by 1

Options:
  -m, --message <msg>     Custom git commit message
                          (default: "chore: bump version to <version> (build <build>)")
  --no-commit             Only update version.json without creating a git commit
  --push                  After committing on main, run "git push origin main main:release"
                          to trigger the Android release workflow
  --dry-run               Preview the version bump and git commands without making changes
  -h, --help              Show this help message

Examples:
  ./scripts/release.sh patch
  ./scripts/release.sh minor -m "release: add Quick Rules support"
  ./scripts/release.sh major -m "chore: release 1.0.0" --push
  ./scripts/release.sh patch --dry-run
EOF
}

BUMP_KIND=""
COMMIT_MESSAGE=""
NO_COMMIT=false
DO_PUSH=false
DRY_RUN=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    patch|minor|major)
      if [[ -n "$BUMP_KIND" ]]; then
        echo "Error: bump type already specified: ${BUMP_KIND}" >&2
        exit 1
      fi
      BUMP_KIND="$1"
      shift
      ;;
    -m|--message)
      if [[ $# -lt 2 ]]; then
        echo "Error: $1 requires a commit message argument" >&2
        exit 1
      fi
      COMMIT_MESSAGE="$2"
      shift 2
      ;;
    --no-commit)
      NO_COMMIT=true
      shift
      ;;
    --push)
      DO_PUSH=true
      shift
      ;;
    --dry-run)
      DRY_RUN=true
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    -*)
      echo "Error: unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
    *)
      if [[ -z "$BUMP_KIND" && "$1" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
        BUMP_KIND="$1"
        shift
      else
        echo "Error: invalid argument: $1" >&2
        usage >&2
        exit 1
      fi
      ;;
  esac
done

if [[ -z "$BUMP_KIND" ]]; then
  echo "Error: missing bump type (patch | minor | major | X.Y.Z)" >&2
  usage >&2
  exit 1
fi

if [[ "$DO_PUSH" == true && "$NO_COMMIT" == true ]]; then
  echo "Error: --push cannot be combined with --no-commit" >&2
  exit 1
fi

if [[ ! -f "$VERSION_FILE" ]]; then
  echo "Error: version.json not found at ${VERSION_FILE}" >&2
  exit 1
fi

# Read and compute next version & build via node (already required by repo scripts)
read -r CURRENT_VERSION CURRENT_BUILD NEXT_VERSION NEXT_BUILD < <(
  node -e '
    const fs = require("fs");
    const filePath = process.argv[1];
    const kind = process.argv[2];
    const data = JSON.parse(fs.readFileSync(filePath, "utf8"));
    const curVer = String(data.version || "").trim();
    const curBuild = Number(data.build);
    if (!/^\d+\.\d+\.\d+$/.test(curVer)) {
      console.error(`Invalid current version in version.json: "${curVer}"`);
      process.exit(1);
    }
    if (!Number.isInteger(curBuild) || curBuild < 1) {
      console.error(`Invalid current build in version.json: "${data.build}"`);
      process.exit(1);
    }
    const [maj, min, pat] = curVer.split(".").map(Number);
    let nextVer;
    if (kind === "patch") {
      nextVer = `${maj}.${min}.${pat + 1}`;
    } else if (kind === "minor") {
      nextVer = `${maj}.${min + 1}.0`;
    } else if (kind === "major") {
      nextVer = `${maj + 1}.0.0`;
    } else if (/^\d+\.\d+\.\d+$/.test(kind)) {
      if (kind === curVer) {
        console.error(`Target version "${kind}" equals current version "${curVer}"`);
        process.exit(1);
      }
      nextVer = kind;
    } else {
      console.error(`Unsupported bump kind: "${kind}"`);
      process.exit(1);
    }
    const nextBuild = curBuild + 1;
    process.stdout.write(`${curVer} ${curBuild} ${nextVer} ${nextBuild}\n`);
  ' "$VERSION_FILE" "$BUMP_KIND"
)

if [[ -z "$COMMIT_MESSAGE" ]]; then
  COMMIT_MESSAGE="chore: bump version to ${NEXT_VERSION} (build ${NEXT_BUILD})"
fi

cd "$REPO_ROOT"

CURRENT_BRANCH="$(git rev-parse --abbrev-ref HEAD)"
if [[ "$NO_COMMIT" == false && "$CURRENT_BRANCH" == "release" ]]; then
  echo "Error: never commit directly to the 'release' branch. Switch to 'main' first." >&2
  exit 1
fi

if [[ "$DO_PUSH" == true && "$CURRENT_BRANCH" != "main" ]]; then
  echo "Error: --push is only allowed from 'main' (current branch: ${CURRENT_BRANCH})." >&2
  exit 1
fi

echo "Version: ${CURRENT_VERSION} -> ${NEXT_VERSION}"
echo "Build:   ${CURRENT_BUILD} -> ${NEXT_BUILD}"
if [[ "$NO_COMMIT" == false ]]; then
  echo "Commit:  ${COMMIT_MESSAGE}"
fi

if [[ "$DRY_RUN" == true ]]; then
  echo "[dry-run] Would write ${VERSION_FILE}:"
  printf '{\n  "version": "%s",\n  "build": %s\n}\n' "$NEXT_VERSION" "$NEXT_BUILD"
  if [[ "$NO_COMMIT" == false ]]; then
    echo "[dry-run] Would run: git add version.json && git commit -m \"${COMMIT_MESSAGE}\" -- version.json"
  fi
  if [[ "$DO_PUSH" == true ]]; then
    echo "[dry-run] Would run: git push origin main main:release"
  fi
  exit 0
fi

# Atomic write to version.json
TMP_FILE="${VERSION_FILE}.tmp"
printf '{\n  "version": "%s",\n  "build": %s\n}\n' "$NEXT_VERSION" "$NEXT_BUILD" > "$TMP_FILE"
mv "$TMP_FILE" "$VERSION_FILE"

echo "Updated ${VERSION_FILE}"

if [[ "$NO_COMMIT" == false ]]; then
  git add -- version.json
  git commit -m "$COMMIT_MESSAGE" -- version.json
  echo "Committed version.json on branch '${CURRENT_BRANCH}'"
fi

if [[ "$DO_PUSH" == true ]]; then
  git push origin main main:release
  echo "Pushed main and promoted to release (v${NEXT_VERSION}, build ${NEXT_BUILD})"
else
  echo ""
  echo "Next step to publish:"
  echo "  git push origin main main:release"
fi
