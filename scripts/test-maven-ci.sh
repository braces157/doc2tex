#!/usr/bin/env bash
# Simulate CI failures in an isolated directory without altering the real wrapper.
set -euo pipefail
runner="$(cd "$(dirname "$0")" && pwd)/maven-ci.sh"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
cat > mvnw <<'EOF'
#!/usr/bin/env bash
set -eu
[[ "$1" == "-B" && "$2" == "an argument" ]]
echo attempt >> attempts
case "$CASE" in
  wrapper) echo 'wget: Failed to fetch https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.10.3/apache-maven-3.10.3-bin.tar.gz' ;;
  rate) echo 'Could not transfer artifact a:b:pom:1 from/to central (https://repo.maven.apache.org/maven2): HTTP Status: 429' ;;
  tests) echo 'Could not transfer artifact a:b: Connection reset'; echo '[ERROR] There are test failures.' ;;
  compile) echo '[ERROR] COMPILATION ERROR' ;;
  permanent) echo 'Could not transfer artifact a:b from/to central: status code: 404' ;;
  ok) exit 0 ;;
esac
if [[ "$CASE" == wrapper && $(wc -l < attempts) -eq 2 ]]; then exit 0; fi
exit 7
EOF
printf '#!/usr/bin/env bash\nexit 0\n' > sleep
chmod +x mvnw sleep
export PATH="$tmp:$PATH"
check() {
  : > attempts
  local result=0
  CASE="$1" bash "$runner" -B "an argument" > log 2>&1 || result=$?
  if [[ "$result" != "$2" || $(wc -l < attempts) -ne "$3" ]]; then
    cat log
    echo "Unexpected retry behavior for $1" >&2
    exit 1
  fi
}
check ok 0 1
check wrapper 0 2
check rate 7 3
check tests 7 1
check compile 7 1
check permanent 7 1
echo 'PASS Maven retries, argument forwarding and exit codes'
