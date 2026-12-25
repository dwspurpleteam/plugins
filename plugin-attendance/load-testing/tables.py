"""Reproduce the numeric report tables and SVGs from the measurements."""

import math
from pathlib import Path
import sys

from matrix import tests
from metrics import Run, groups, platform, runs, stats, summarize
from verify import SEC, read

report = Path("docs/load-testing")
figures = report / "figures"
cases = ["1_3_0", "5_15_0", "10_30_0", "50_150_0"]
browser_cases = ["e1", "e2", "e3", "e4"]


def num(x):
    return f"{x:.2f}".replace(".", ",") if isinstance(x, float) else str(x)


def table(header, rows):
    return "\n".join(
        "| " + " | ".join(map(num, row)) + " |"
        for row in [header, ["---"] + ["---:"] * (len(header) - 1), *rows]
    )


def compact(q):
    return " / ".join(map(num, q))


def latency(items):
    return table(
        ["Операция", "N", "p50, мс", "p95, мс", "p99, мс", "Максимум, мс"],
        [[label, *values] for label, values in items],
    )


def block(batch, labels, stages=None):
    data = summarize(batch, stages)
    return [(label, data[key]) for key, label in labels]


def throughput(batch):
    duration = sum((r.end - r.begin) / SEC for r in batch)
    windows = sum((r.stages["end"] - r.stages["burst"]) / SEC for r in batch)
    waves = [row for r in batch for row in r.wave_rates if row[0] != "end"]
    return [
        duration,
        sum(len(r.http) for r in batch),
        sum(len(r.http) for r in batch) / duration,
        sum(len(r.polls) for r in batch) / windows,
        sum(row[1] for row in waves) / sum(row[1] / row[2] for row in waves),
        max(row[3] for row in waves),
    ]


def short_tables(g):
    tables = {}
    series = {k: summarize(batch) for k, batch in g.items()}
    for key in ("event", "poll", "activate", "callback", "pdf", "csv", "archive"):
        tables[key] = latency([(k.split("_")[0] + " × 30", series[k][key]) for k in cases])
    tables["detail"] = table(
        ["Звонки", "Вход", "Выход", "Конец звонка", "До записи в gRPC", "От записи до конца callback"],
        [
            [
                k.split("_")[0],
                *(compact(series[k][o]) for o in ("join", "leave", "end", "enqueue", "wire")),
            ]
            for k in cases
        ],
    )
    tables["rates"] = table(
        [
            "Звонки",
            "Время, с",
            "HTTP, шт.",
            "HTTP/с",
            "Опросов/с",
            "Событий/с",
            "Постановка волны, мс, макс.",
        ],
        [[k.split("_")[0], *throughput(g[k])] for k in cases],
    )
    tables["repeat"] = table(
        [
            "Звонки",
            "p95 событий, мс по повторам",
            "p95 опроса, мс по повторам",
            "Получено опросов по повторам",
        ],
        [
            [
                k.split("_")[0],
                *(
                    compact([summarize([r])[o][i] for r in g[k]])
                    for o, i in (("event", 2), ("poll", 2), ("poll", 0))
                ),
            ]
            for k in cases
        ],
    )
    tables["render"] = table(
        ["Звонки", "PDF внутри JVM", "CSV внутри JVM"],
        [
            [k.split("_")[0], compact(series[k]["java_pdf"]), compact(series[k]["java_csv"])]
            for k in cases
        ],
    )
    tables["clients"] = table(
        [
            "Вкладки / выгрузки",
            "События повторного входа",
            "Опрос в фазе возврата",
            "Опрос за весь профиль",
            "Опросов/с",
        ],
        [
            [
                label,
                compact(summarize(g[k], ["return"])["event"]),
                compact(summarize(g[k], ["return"])["poll"]),
                compact(series[k]["poll"]),
                throughput(g[k])[3],
            ]
            for k, label in [
                ("10_30_0", "30 / нет"),
                ("10_300_0", "300 / нет"),
                ("10_300_1", "300 / да"),
            ]
        ],
    )
    tables["history"] = table(
        ["Визиты", "Событие", "PDF по HTTP", "CSV по HTTP", "Файл, КиБ¹"],
        [
            [
                30 * n,
                *(compact(summarize(g["history"], ["h" + str(n)])[o]) for o in ("event", "pdf", "csv")),
                max(
                    f.stat().st_size / 1024
                    for r in g["history"]
                    for f in (runs / r.name / "store").glob("*.json")
                    if read(f)["callId"] == "d" + str(n)
                ),
            ]
            for n in (1, 10, 40)
        ],
    )
    tables["pages"] = latency(
        [
            (str(n) + " звонков", summarize(g["archive"], ["pages" + str(n)])["page"])
            for n in (10, 80, 150, 220)
        ]
    )
    labels = [
        ("activate", "Запуск"),
        ("stop", "Остановка"),
        ("event", "Событие"),
        ("poll", "Опрос"),
        ("archive", "Архив"),
        ("pdf", "PDF по HTTP"),
        ("csv", "CSV по HTTP"),
        ("java_pdf", "Рендеринг PDF"),
        ("java_csv", "Рендеринг CSV"),
    ]
    tables["mixed"] = latency(block(g["mixed"], labels))
    tables["stress"] = table(
        ["Активные звонки", "Вкладки", "События", "Опрос", "Активация новой группы"],
        [
            [
                n,
                n * 3,
                *(
                    compact(summarize(g["stress"], ["limit" + str(n)])[k])
                    for k in ("event", "poll", "activate")
                ),
            ]
            for n in (10, 30, 60, 90, 100)
        ],
    )
    tables["release"] = latency(
        block(g["stress"], [("reject", "Отказ сверх лимита"), ("stop", "Деактивация")])
        + block(
            g["stress"],
            [("activate", "Повторный запуск"), ("event", "События после очистки")],
            ["recovery"],
        )
    )
    resource_rows = []
    for k, label in list(zip(cases, ["1", "5", "10", "50"])) + [
        ("10_300_1", "10 и выгрузки"),
        ("mixed", "Смешанный"),
        ("stress", "Стресс"),
        ("history", "История"),
    ]:
        resources = [r.usage() for r in g[k]]
        resource_rows.append(
            [
                label,
                sum(x["n"] for x in resources),
                *(
                    max(x[f] for x in resources)
                    for f in (
                        "cpu",
                        "cpuPeak",
                        "genCPU",
                        "genRSS",
                        "rss",
                        "heap",
                        "threads",
                        "tcp",
                        "write",
                        "storage",
                    )
                ),
                sum(x["gc"] for x in resources),
                sum(x["gcMs"] for x in resources),
            ]
        )
    tables["resources"] = table(
        [
            "Профиль",
            "N",
            "CPU",
            "Пик CPU",
            "CPU генератора",
            "RSS генератора",
            "RSS",
            "Куча",
            "Потоки",
            "TCP",
            "Запись, МиБ/с",
            "JSON",
            "GC",
            "GC, мс",
        ],
        resource_rows,
    )
    tables["audit"] = table(
        ["Профиль", "Прогоны", "События", "HTTP", "Проверки состава¹", "Архив²", "PDF / CSV"],
        [
            [
                k,
                len(batch),
                sum(len(r.events) for r in batch),
                sum(len(r.http) for r in batch),
                series[k]["check"][0],
                series[k]["archive"][0] + series[k].get("page", [0])[0],
                f"{series[k]['pdf'][0]} / {series[k]['csv'][0]}",
            ]
            for k, batch in g.items()
        ],
    )
    lim = []
    for k in (cases[0], cases[2], cases[3]):
        b = [Run(runs / (k + "_limited_" + str(i))) for i in range(1, 4)]
        series_l = summarize(b)
        peaks = [read(runs / r.name / "limit.json") for r in b]
        assert all(not c["oom"] and c["running"] for c in peaks)
        lim.append(
            [
                k.split("_")[0],
                *(compact(series_l[key]) for key in ("event", "poll", "pdf")),
                compact([c["peak"] / 2**20 for c in peaks]),
                max(r.usage()["heap"] for r in b),
            ]
        )
    tables["limited"] = table(
        ["Звонки", "События", "Опрос", "PDF по HTTP", "Пики cgroup, МиБ по повторам", "Куча, МиБ"], lim
    )
    tables["original"] = table(
        ["Профиль", "События по системным часам", "Опрос по таймеру клиента"],
        [
            [k, compact(s["event"]), compact(s["poll"])]
            for k in cases + ["mixed", "stress"]
            for s in [summarize([Run(runs / "utc" / r.name) for r in g[k]])]
        ],
    )
    return tables


def browser_tables():
    data = platform(browser_cases)
    measurements = [
        ("open", "Кнопка запуска → первая строка"),
        ("connect", "Подключение LiveKit"),
        ("joinDOM", "Начало подключения → DOM"),
        ("leaveDOM", "Начало отключения → DOM"),
        ("java_onEvent", "Обработчик Java"),
        ("pdf", "Получение PDF"),
        ("csv", "Получение CSV"),
        ("java_pdf", "Рендеринг PDF"),
        ("java_csv", "Рендеринг CSV"),
    ]
    guests = [
        v
        for name in browser_cases
        for v in read(Path("data/platform") / name / "browser.json")["guests"]
    ]
    return {
        "browser": latency(
            [(label, data[key]) for key, label in measurements]
            + [
                (
                    "DOM минус завершение connect",
                    stats([v["joinedDOM"] - v["connected"] for v in guests]),
                )
            ]
        )
    }


def long_tables(r):
    active = [f"s{i}" for i in range(1, 92)]
    windows = [(1, 16), (16, 31), (31, 46), (46, 61), (61, 76), (76, 92)]
    rows = []
    for start, stop in windows:
        u = r.usage(r.stages[f"s{start}"], r.stages[f"s{stop}"] if stop < 92 else r.stages["final"])
        data = summarize([r], active[start - 1 : stop - 1])
        rows.append(
            [
                f"{start}–{stop - 1}",
                compact(data["event"]),
                compact(data["poll"]),
                u["rss"],
                u["floor"],
                u["heap"],
                u["threads"],
                u["tcp"],
                u["storage"],
                u["cpu"],
                u["write"],
            ]
        )
    return {
        "soak": table(
            [
                "Минуты",
                "События",
                "Опрос",
                "RSS",
                "Куча min",
                "Куча max",
                "Потоки",
                "TCP",
                "JSON",
                "CPU",
                "Запись, МиБ/с",
            ],
            rows,
        ),
        "long": latency(
            block(
                [r],
                [
                    ("event", "События"),
                    ("callback", "Обработчик"),
                    ("activate", "Запуск"),
                    ("stop", "Остановка"),
                    ("poll", "Опрос"),
                    ("archive", "Архив"),
                    ("pdf", "PDF"),
                    ("csv", "CSV"),
                    ("java_evictStale", "Фоновая обработка"),
                ],
                active,
            )
        ),
    }


def svg(title, unit, values, ticks, limit, colors):
    drawing = [
        '<svg xmlns="http://www.w3.org/2000/svg" width="920" height="360" viewBox="0 0 920 360">',
        '<rect width="920" height="360" fill="white"/>',
        '<g font-family="Arial,sans-serif" fill="#192d45" font-size="15">',
        f'<text x="32" y="34" font-size="21" font-weight="bold">{title}</text>',
    ]
    for i in range(6):
        y = 290 - 42 * i
        drawing.extend(
            [
                f'<path d="M75 {y}H884" stroke="#dedfe5"/>',
                f'<text x="64" y="{y + 5}" text-anchor="end">{limit * i // 5}</text>',
            ]
        )
    for i, tick in enumerate(ticks):
        if tick != "":
            drawing.append(
                f'<text x="{75 + i * 805 / (len(ticks) - 1):.2f}" y="316" text-anchor="middle">{tick}</text>'
            )
    for i, ((label, points), color) in enumerate(zip(values.items(), colors)):
        drawing.append(
            f'<text x="{75 + i * 245}" y="62" fill="{color}" font-weight="bold">{label}</text>'
        )
        coords = [(75 + 805 * x, 290 - 210 * y / limit) for x, y in points]
        assert all(y >= 79 for x, y in coords)
        line = " ".join(f"{x:.2f},{y:.2f}" for x, y in coords)
        drawing.append(f'<polyline points="{line}" fill="none" stroke="{color}" stroke-width="2.4"/>')
        if len(points) < 10:
            drawing.extend(f'<circle cx="{x}" cy="{y}" r="5" fill="{color}"/>' for x, y in coords)
    return "\n".join(
        drawing + [f'<text x="480" y="346" text-anchor="middle">{unit}</text>', "</g></svg>"]
    )


def charts(g, r):
    colors = ["#135493", "#b44116", "#16705b"]
    scale = {
        key: [(i / 3, summarize(g[k])[op][2]) for i, k in enumerate(cases)]
        for key, op in (("Отправка → обработка", "event"), ("Обработчик", "callback"), ("Опрос", "poll"))
    }
    rss = [
        ((t - r.stages["s1"]) / SEC / 60 / 93, size / 2**20)
        for t, stage, size, *rest in r.resources
        if t >= r.stages["s1"]
    ]
    heap = [
        ((t - r.stages["s1"]) / SEC / 60 / 93, size) for t, size, *rest in r.heap if t >= r.stages["s1"]
    ]
    return {
        "scale": svg(
            "p95 задержки, мс",
            "Профиль по числу одновременных звонков",
            scale,
            [1, 5, 10, 50],
            1000 * math.ceil(max(y for x, y in scale["Отправка → обработка"]) / 1000),
            colors,
        ),
        "memory": svg(
            "Память JVM, МиБ",
            "Минуты от начала нагрузки",
            {"RSS": rss, "Куча": heap},
            [i if i % 15 == 0 else "" for i in range(94)],
            100 * math.ceil(max(y for x, y in rss + heap) / 100),
            colors,
        ),
    }


if __name__ == "__main__":
    g = groups(tests)
    r = Run(runs / "linux91")
    material = {**short_tables(g), **browser_tables(), **long_tables(r)}
    target = report / "report.md"
    content = target.read_text(encoding="utf-8")
    for name, value in material.items():
        marker = f"<!-- {name} -->"
        assert content.count(marker) == 2, name
        before, old, after = content.split(marker)
        content = before + marker + "\n\n" + value + "\n\n" + marker + after
    files = {target: content, **{figures / (k + ".svg"): v + "\n" for k, v in charts(g, r).items()}}
    for path, text in files.items():
        if "--write" in sys.argv:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8", newline="\n")
        else:
            assert text == path.read_text(encoding="utf-8"), path
    print(len(material), "tables and", len(files) - 1, "figures checked")
