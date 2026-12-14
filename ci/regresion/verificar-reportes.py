#!/usr/bin/env python3
"""Rechaza reportes vacíos y omisiones inesperadas. Maven conserva su propio código."""
import csv
import json
from datetime import date
import re
import sys
from collections import defaultdict
from pathlib import Path
from xml.etree import ElementTree as ET


def cases(scope, path):
    with open(path, encoding="utf-8") as file:
        rows = list(csv.DictReader(file, delimiter="\t"))
    config = json.loads(Path(path).with_name("selecciones.json").read_text(encoding="utf-8"))
    assert config["version"] == 2
    assert len(rows) == config["catalogo"] == len({r["CP"] for r in rows})
    assert len({(r["Clase"], r["Metodo"]) for r in rows}) == len(rows)
    for r in rows:
        assert r["Estado"] in ("activa", "omitida", "fuera-alcance", "cuarentena")
        assert int(r["Invocaciones"]) > 0
        assert (r["Estado"] == "cuarentena") == (r["CP"] in config["cuarentena"])
    expected = config["capas"][scope]
    selected = [r for r in rows if scope in r["Capas"].split(",")]
    ids = {r["CP"] for r in selected}
    assert len(ids) == expected["casos"], (scope, len(ids))
    assert sum(int(r["Invocaciones"]) for r in selected) == expected["invocaciones"]
    assert {r["CP"] for r in selected if r["Estado"] == "omitida"} == set(expected["omitidos"])
    assert all(r["Estado"] != "fuera-alcance" for r in selected)
    if scope == "cuarentena":
        assert ids == set(config["cuarentena"])
    if scope in ("pr", "smoke", "completa"):
        for cp, info in config["cuarentena"].items():
            assert cp not in ids and info["responsable"] and info["ticket"]
            assert set(info["alternativas"]) <= ids - set(expected["omitidos"])
            assert date.today() <= date.fromisoformat(info["hasta"]), f"{cp}: cuarentena vencida"
            print(f'{cp} NO EJECUTADA en {scope}: {info}; ejecutar capa cuarentena', file=sys.stderr)
    return selected


def verify(mode, args):
    rows = []
    required = set()
    if mode == "cp":
        rows, args = cases(*args[:2]), args[2:]
    elif mode == "it":
        required, args = set(args[0].split(",")), args[1:]
    counts = defaultdict(list)
    report_classes = set()
    for folder in args:
        for report in sorted(Path(folder).glob("TEST-*.xml")):
            if required and report.stem.rsplit(".", 1)[-1] not in required:
                continue
            suite = ET.parse(report).getroot()
            if any(test.find("skipped") is None for test in suite.findall("testcase")):
                report_classes.add(report.stem.rsplit(".", 1)[-1])
            for test in suite.findall("testcase"):
                cls = test.attrib["classname"].rsplit(".", 1)[-1]
                method = re.split(r"[\[(]", test.attrib["name"], maxsplit=1)[0]
                counts[cls, method].append(test)
    tests = [test for group in counts.values() for test in group]
    skipped = sum(test.find("skipped") is not None for test in tests)
    failures = sum(test.find("failure") is not None for test in tests)
    errors = sum(test.find("error") is not None for test in tests)
    print(f"total={len(tests)} aprobadas={len(tests)-skipped-failures-errors} "
          f"fallas={failures} errores={errors} omitidas={skipped}")
    assert len(tests) > skipped, "No hubo pruebas activas"
    if mode == "smoke":
        assert len(tests) == 3 and not skipped, "Se esperan exactamente tres pruebas activas"
    if required:
        active_classes = {cls for (cls, _), group in counts.items()
                          if any(test.find("skipped") is None for test in group)}
        missing = required - (active_classes | report_classes)
        assert not missing, f"Clases sin prueba activa: {sorted(missing)}"
    for row in rows:
        group = counts[row["Clase"], row["Metodo"]]
        actual = len(group)
        omitted = sum(test.find("skipped") is not None for test in group)
        assert actual == int(row["Invocaciones"]), (row["CP"], actual)
        expected = actual if row["Estado"] == "omitida" else 0
        assert omitted == expected, (row["CP"], omitted, expected)
    if rows:
        assert set(counts) == {(row["Clase"], row["Metodo"]) for row in rows}, "Selección ejecutada distinta"
    if "CarreraUltimoCupoIT" in required:
        for name in ("ultimoCupo", "bloqueVacio"):
            group = counts["CarreraUltimoCupoIT", name]
            assert len(group) == 10 and all(x.find("skipped") is None for x in group), name
    assert not (failures or errors), "Los reportes contienen fallas o errores"


if __name__ == "__main__":
    if not __debug__:
        sys.exit("El guard necesita aserciones activas")
    mode, *args = sys.argv[1:]
    if mode == "selector":
        print(",".join(f'{row["Clase"]}#{row["Metodo"]}' for row in cases(*args)))
    else:
        verify(mode, args)
