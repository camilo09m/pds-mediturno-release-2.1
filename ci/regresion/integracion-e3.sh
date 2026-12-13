#!/usr/bin/env bash
set -euo pipefail

layer=${1:?Uso: bash ejecutar-regresion.sh smoke|historica|pr|cuarentena|nightly|release}
case "$layer" in smoke|historica|pr|cuarentena|nightly|release) ;; *) exit 64 ;; esac
scripts=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
results=${QA_RESULTS:-"$PWD/qa-results"}
mkdir -p "$results"
results=$(cd "$results" && pwd)
start=$SECONDS
app_pid=
finish() {
  status=$?
  if [[ -n "$app_pid" ]]; then
    if kill -0 "$app_pid" 2>/dev/null; then kill "$app_pid"; fi
    if wait "$app_pid"; then :; fi
  fi
  printf 'fin=%s\nduracion_s=%s\ncodigo_salida=%s\n' "$(date -Is)" "$((SECONDS-start))" "$status" | tee -a "$results/ejecucion.txt"
  exit "$status"
}
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
exec > >(tee "$results/maven.log") 2>&1
printf 'inicio=%s\ncapa=%s\nref=%s\ncommit=%s\n' "$(date -Is)" "$layer" "${GITHUB_REF:-${QA_REF:-aislada}}" "${GITHUB_SHA:-${QA_COMMIT:-sin declarar}}" > "$results/ejecucion.txt"
uname -srm
cp "$scripts"/{casos.tsv,selecciones.json} "$results/"
mvn -v
# Trabajar en checkout limpio o copia efímera; clean evita que el guard lea XML previos.
if [[ "$layer" != smoke ]]; then mvn -B -ntp -T 3 clean test-compile; fi
run() {
  printf '+ '; printf '%q ' "$@"; printf '\n'
  "$@"
}
verify_report() {
  run python3 -E "$scripts/verificar-reportes.py" "$@"
}
smoke() {
  local selector='DescuentosTest#cu08_adultoMayorDescuenta10PorCientoDelCopagoIsapre+cu11_adultoMayorConConvenioEmpresaDescuentoCopago,BonificacionTest#cu05_bonificacionIsapreSobreTope'
  run mvn -B -ntp -Prapido -pl ms-tarificacion clean test "-Dtest=$selector" -DfailIfNoTests=true
  verify_report smoke ms-tarificacion/target/surefire-reports
  system_tests smoke
}
start_system() {
  local goals=(package)
  if [[ "$layer" == smoke ]]; then goals=(clean package); fi
  run mvn -B -ntp -pl ms-reservas -DskipTests "${goals[@]}" || return $?
  local boot_start=$SECONDS port=
  : > "$results/aplicacion.log" || return 1
  java -jar ms-reservas/target/ms-reservas-2.1.0.jar --spring.profiles.active=efimero \
    --server.address=127.0.0.1 --server.port=0 --mediturno.vencimiento-ofertas.habilitado=false \
    > "$results/aplicacion.log" 2>&1 &
  app_pid=$!
  while (( SECONDS-boot_start < 90 )); do
    kill -0 "$app_pid" || return 1
    port=$(sed -nE 's/.*Tomcat started on port ([0-9]+).*/\1/p' "$results/aplicacion.log" | tail -n 1)
    if [[ -n "$port" ]] && curl -fsS --max-time 2 "http://127.0.0.1:$port/actuator/health" > "$results/salud.json"; then
      base_url=http://127.0.0.1:$port
      printf 'arranque_efimero_s=%s\n' "$((SECONDS-boot_start))" >> "$results/ejecucion.txt"
      return
    fi
    sleep 1
  done
  echo 'El sistema efímero no quedó disponible' >&2
  return 1
}
system_tests() {
  local scope=$1 selector status=0 guard=0
  start_system || return $?
  selector=$(verify_report selector "$scope" "$scripts/casos.tsv" | tail -n 1) || return $?
  run mvn -B -ntp -Psistema -pl ms-reservas test "-Dtest=$selector" -DfailIfNoTests=true \
    "-Dapi.baseUrl=$base_url" "-Dui.baseUrl=$base_url" -Djunit.jupiter.execution.parallel.enabled=false || status=$?
  verify_report cp "$scope" "$scripts/casos.tsv" ms-reservas/target/surefire-reports || guard=$?
  if (( status != 0 )); then return "$status"; fi
  return "$guard"
}
integration_tests() {
  local classes=$1
  shift
  # -Dtest evita ejecutar de nuevo el sistema y los unitarios ya comprobados.
  run mvn -B -ntp "$@" verify -Dtest=NoAplicaEnEstePaso -Dsurefire.failIfNoSpecifiedTests=false \
    "-Dit.test=$classes" -Dfailsafe.failIfNoSpecifiedTests=false -Djunit.jupiter.execution.parallel.enabled=false \
    "-Dui.baseUrl=$base_url" "-Dmediturno.base-url=$base_url"
  verify_report it "$classes" */target/failsafe-reports
}

start_system
echo "preparacion_s=$((SECONDS-start))" >> "$results/ejecucion.txt"
test_start=$SECONDS
rm -f contratos/pacts/ms-reservas-ms-{pacientes,tarificacion}.json
run mvn -B -ntp -pl ms-reservas test '-Dtest=*PactTest'
verify_report it PacientesPactTest,TarificacionPactTest ms-reservas/target/surefire-reports
classes=$(find ms-*/src/test -name '*IT.java' ! -name CarreraUltimoCupoIT.java -printf '%f\n' | sed 's/\.java$//' | sort | paste -sd,)
echo "$classes" > "$results/clases.txt"
status=0
run mvn -B -ntp -T 3 -fae -Psistema verify -Dtest=NoAplica -Dsurefire.failIfNoSpecifiedTests=false \
  "-Dit.test=$classes" -Dfailsafe.failIfNoSpecifiedTests=false -Djunit.jupiter.execution.parallel.enabled=false \
  "-Dui.baseUrl=$base_url" "-Dmediturno.base-url=$base_url" || status=1
verify_report it "$classes" */target/failsafe-reports || status=1
run mvn -B -ntp -pl ms-reservas verify -Dtest=NoAplica -Dsurefire.failIfNoSpecifiedTests=false \
  -Dit.test=CarreraUltimoCupoIT '-Djunit.jupiter.conditions.deactivate=org.junit.*DisabledCondition' \
  -Djunit.jupiter.execution.parallel.enabled=false || status=1
verify_report it CarreraUltimoCupoIT ms-reservas/target/failsafe-reports || status=1
python3 -E "$scripts/validar-e3.py" || status=1
echo "ejecucion_s=$((SECONDS-test_start))" >> "$results/ejecucion.txt"
(( SECONDS-start < 480 )) || status=1
exit "$status"
