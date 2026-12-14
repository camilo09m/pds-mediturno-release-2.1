#!/usr/bin/env bash
set -euo pipefail
scripts=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
results=${QA_RESULTS:-"$PWD/qa-results"}
mkdir -p "$results/diagnostico"
results=$(cd "$results" && pwd)
export QA_RESULTS="$results"
if [[ ${1:-} != --supervisado ]]; then
  [[ ${1:-} == release ]] || exit 64
  exec python3 -E "$scripts/supervisar-e3.py" "$scripts/integracion-e3.sh"
fi

start=$SECONDS
app_pid=
status=0
exec > >(tee "$results/maven.log") 2>&1
printf 'inicio=%s\ncapa=integracion\nref=%s\ncommit=%s\n' "$(date -Is)" "${GITHUB_REF:-${QA_REF:-aislada}}" "${GITHUB_SHA:-${QA_COMMIT:-sin declarar}}" > "$results/ejecucion.txt"
printf 'evento\tetapa\tfecha\tsegundos\tcodigo\n' > "$results/etapas.tsv"
stage() {
  local name=$1 begin=$SECONDS rc=0
  shift
  printf 'inicio\t%s\t%s\t%s\t-\n' "$name" "$(date -Is)" "$((SECONDS-start))" | tee -a "$results/etapas.tsv"
  printf '+ '; printf '%q ' "$@"; printf '\n'
  "$@" || rc=$?
  printf 'fin\t%s\t%s\t%s\t%s\n' "$name" "$(date -Is)" "$((SECONDS-begin))" "$rc" | tee -a "$results/etapas.tsv"
  return "$rc"
}
collect() {
  local rc=0
  stage "$@" || rc=$?
  if (( status == 0 )); then status=$rc; fi
}
stop_app() {
  if [[ -n $app_pid ]] && kill -0 "$app_pid" 2>/dev/null; then
    kill -TERM "$app_pid" 2>/dev/null || return 0
    if ! timeout 7s tail --pid="$app_pid" -f /dev/null; then
      timeout -k 1s 3s jcmd "$app_pid" Thread.print > "$results/diagnostico/cierre.txt" 2>&1 || :
      kill -KILL "$app_pid" 2>/dev/null || :
      return 124
    fi
  fi
}
finish() {
  local rc=$? shutdown=0
  trap - EXIT
  stage cierre stop_app || shutdown=$?
  if (( rc == 0 )); then rc=$shutdown; fi
  printf 'fin=%s\nduracion_s=%s\ncodigo_salida=%s\n' "$(date -Is)" "$((SECONDS-start))" "$rc" | tee -a "$results/ejecucion.txt"
  exit "$rc"
}
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

start_app() {
  local begin=$SECONDS port
  # verify vuelve a empaquetar target/*.jar. No servir peticiones desde ese archivo.
  cp ms-reservas/target/ms-reservas-2.1.0.jar "$results/efimero.jar" || return 1
  : > "$results/aplicacion.log" || return 1
  java -jar "$results/efimero.jar" --spring.profiles.active=efimero \
    --server.address=127.0.0.1 --server.port=0 --mediturno.vencimiento-ofertas.habilitado=false \
    > "$results/aplicacion.log" 2>&1 &
  app_pid=$!
  while (( SECONDS-begin < 60 )); do
    kill -0 "$app_pid" || return 1
    port=$(sed -nE 's/.*Tomcat started on port ([0-9]+).*/\1/p' "$results/aplicacion.log" | tail -1)
    if [[ -n $port ]] && curl -fsS --max-time 2 "http://127.0.0.1:$port/actuator/health" > "$results/salud.json"; then
      base_url=http://127.0.0.1:$port
      echo "base_url=$base_url" >> "$results/ejecucion.txt"
      return 0
    fi
    sleep 1
  done
  return 124
}
cp "$scripts"/{casos.tsv,selecciones.json} "$results/"
stage entorno mvn -v
stage preparar mvn -B -ntp -T 3 clean test-compile
stage empaquetar mvn -B -ntp -pl ms-reservas package -DskipTests
stage arranque start_app
echo "preparacion_s=$((SECONDS-start))" >> "$results/ejecucion.txt"
test_start=$SECONDS
rm -f contratos/pacts/ms-reservas-ms-{pacientes,tarificacion}.json
guard=(python3 -E "$scripts/verificar-reportes.py" it)
collect consumidores mvn -B -ntp -pl ms-reservas test '-Dtest=*PactTest' -DfailIfNoTests=true
collect control-consumidores "${guard[@]}" PacientesPactTest,TarificacionPactTest ms-reservas/target/surefire-reports
classes=$(find ms-*/src/test -name '*IT.java' ! -name CarreraUltimoCupoIT.java -printf '%f\n' | sed 's/\.java$//' | sort | paste -sd,)
echo "$classes" > "$results/clases.txt"
common=(-Dtest=NoAplica -Dsurefire.failIfNoSpecifiedTests=false -Djunit.jupiter.execution.parallel.enabled=false -Dfailsafe.exitTimeout=25)
# Tiempo acumulado del fork reutilizado, no de un escenario individual.
collect reactor mvn -B -ntp -T 3 -fae -Psistema verify "${common[@]}" -Dfailsafe.timeout=320 \
  "-Dit.test=$classes" -Dfailsafe.failIfNoSpecifiedTests=false \
  "-Dui.baseUrl=$base_url" "-Dmediturno.base-url=$base_url"
collect control-reactor "${guard[@]}" "$classes" */target/failsafe-reports
collect cucumber-json python3 -c '
import json, sys
with open(sys.argv[1], encoding="utf-8") as report:
    scenarios = [s for f in json.load(report) for s in f["elements"] if s["type"] == "scenario"]
print("Escenarios activos en JSON:", len(scenarios))
sys.exit(0 if len(scenarios) == 4 else 1)' ms-reservas/target/cucumber.json
collect carrera mvn -B -ntp -pl ms-reservas verify "${common[@]}" -Dfailsafe.timeout=115 \
  -Dit.test=CarreraUltimoCupoIT '-Djunit.jupiter.conditions.deactivate=org.junit.*DisabledCondition'
collect control-carrera "${guard[@]}" CarreraUltimoCupoIT ms-reservas/target/failsafe-reports
collect inventario python3 -E "$scripts/validar-e3.py"
echo "ejecucion_s=$((SECONDS-test_start))" >> "$results/ejecucion.txt"
exit "$status"
