"""Expectativas independientes del resultado del proceso Maven."""
from pathlib import Path
from collections import Counter
from xml.etree import ElementTree as ET

expected = {
    'AccesibilidadAuditIT': 1, 'ContextoLevantaIT': 2,
    'ConveniosArchivoIT': 4, 'EntregaLocalIT': 7, 'IdempotenciaConsumidorIT': 3,
    'KafkaControlIT': 2, 'KafkaFallasIT': 5, 'KafkaRespondeIT': 2, 'OfertasRedisIT': 3,
    'PacientesProveedorPactIT': 3, 'PadronPostgresIT': 1, 'PadronRespondeIT': 3,
    'PagoSobreReservaAnuladaIT': 1, 'PostgresRespondeIT': 2, 'PostgresTestcontainersIT': 4,
    'PublicacionFallidaIT': 1, 'RedisRespondeIT': 3, 'ReservaPersistenciaIT': 4,
    'ResilienciaClientesWireMockIT': 42, 'ResilienciaConexionIT': 3, 'ResilienciaToxiproxyIT': 9,
    'RunnerCucumberSmokeIT': 57, 'TarificacionProveedorPactIT': 1, 'TarificacionRespondeIT': 2,
    'ToxiproxyControlIT': 3, 'ValidadorPrevisionWireMockIT': 12, 'WebhookLocalIT': 5,
    'CarreraUltimoCupoIT': 20, 'PacientesPactTest': 3, 'TarificacionPactTest': 1
}
omissions = {'RunnerCucumberSmokeIT': 53, 'ResilienciaClientesWireMockIT': 2, 'ValidadorPrevisionWireMockIT': 3}

if __name__ == '__main__':
    counts, skipped = Counter(), Counter()
    failed = []
    for file in Path('.').glob('ms-*/target/*-reports/TEST-*.xml'):
        suite = file.stem.split('.')[-1]
        for case in ET.parse(file).findall('testcase'):
            cls = suite if suite == 'RunnerCucumberSmokeIT' else case.get('classname').split('.')[-1]
            counts[cls] += 1
            if case.find('skipped') is not None:
                skipped[cls] += 1
            if case.find('failure') is not None or case.find('error') is not None:
                failed.append((cls, case.get('name')))
    print('E3: previstas', sum(expected.values()), 'XML', sum(counts.values()), 'omitidas', dict(skipped))
    print('Faltan', Counter(expected)-counts, 'extra', counts-Counter(expected), 'fallas/errores', failed)
    if counts != expected or skipped != omissions or failed:
        raise SystemExit(1)
