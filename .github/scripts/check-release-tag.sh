#!/usr/bin/env bash
# 릴리스 태그 형식과 빌드 커밋을 확인한다.
# 사용: check-release-tag.sh <태그> <빌드할 커밋 SHA>
# 태그가 원격에 이미 있으면 그 태그가 가리키는 커밋과 빌드 커밋이 같아야 한다.
# 다르면 다른 커밋의 APK가 기존 Release에 덮어써지므로 중단한다.
set -euo pipefail

tag="$1"
sha="$2"

if ! [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?$ ]]; then
  echo "::error::릴리스 태그는 v0.2.0 처럼 v+숫자.숫자.숫자 형식이어야 합니다: $tag"
  exit 1
fi

# 주석 태그는 ^{} 줄이 실제 커밋을 가리킨다. 없으면 가벼운 태그의 값을 쓴다.
refs=$(git ls-remote --tags origin "refs/tags/$tag" "refs/tags/$tag^{}")
tag_commit=$(awk -v r="refs/tags/$tag^{}" '$2 == r { print $1 }' <<<"$refs")
[ -n "$tag_commit" ] || tag_commit=$(awk -v r="refs/tags/$tag" '$2 == r { print $1 }' <<<"$refs")

if [ -z "$tag_commit" ]; then
  echo "태그 $tag 가 아직 없습니다. 커밋 $sha 에 새로 만듭니다."
elif [ "$tag_commit" != "$sha" ]; then
  echo "::error::태그 $tag 는 이미 커밋 ${tag_commit:0:7} 을 가리키는데 이번 실행은 커밋 ${sha:0:7} 을 빌드합니다. 다른 커밋의 APK로 기존 Release를 덮어쓰지 않도록 중단합니다. 새 버전이면 v0.1.1 처럼 새 태그를 입력하세요."
  exit 1
else
  echo "태그 $tag 가 빌드 커밋 ${sha:0:7} 과 같습니다. 기존 Release의 APK를 다시 빌드해 교체합니다."
fi
