#!/usr/bin/env bash
# Measures the species search (target: p95 <= 300 ms per case) on an ingested database.
#
# For each term and language: EXPLAIN (ANALYZE, BUFFERS) of the search query, run twice, then
# REQUESTS sequential HTTP requests with previews on and off. The first EXPLAIN is only as cold as
# the database cache happens to be: restart PostgreSQL before the run for a cold figure.
#
# Prerequisites: a migrated and ingested database, and a running API on it. Previews on queue GBIF
# fills, which write to the database and call `observation.gbif.base-url`: run the API on a copy of
# the database, or with a stubbed GBIF, when this matters.
#
# Usage:
#   TOKEN=<access token> dev/bench-taxon-search.sh
#   PWD_A=<password of dev-user-a> dev/bench-taxon-search.sh   # token from the dev Keycloak
#
# Environment:
#   BASE_URL       API under test (default http://localhost:8080)
#   DB_NAME        database of that API, for the plans and the counts (default plantaludum)
#   DB_CONTAINER   PostgreSQL container (default plantaludum-postgres)
#   REQUESTS       HTTP requests per case (default 200)
#   SIZE           page size (default 20)
#   PLANS_FILE     file that receives the full plans (default none)
#   IMAGES_TERM    instead of the latency run, measure the photo fill: search this term with a page of 5,
#                  then time until no result is PENDING (<= 6 s on 5 taxa never fetched, with
#                  the real GBIF)
set -euo pipefail

if [[ -z "${TOKEN:-}" ]]; then
  : "${PWD_A:?set TOKEN, or PWD_A to get one from the dev Keycloak (dev/keycloak-dev-setup.sh)}"
  TOKEN=$(curl -fsS -X POST "http://localhost:8095/realms/plantaludum/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=plantaludum-dev-cli -d username=dev-user-a -d "password=$PWD_A" \
    | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
fi
export TOKEN

exec python3 - <<'PYTHON'
import http.client, json, math, os, re, subprocess, sys, time, urllib.parse

BASE = urllib.parse.urlsplit(os.environ.get("BASE_URL", "http://localhost:8080"))
DB = os.environ.get("DB_NAME", "plantaludum")
CONTAINER = os.environ.get("DB_CONTAINER", "plantaludum-postgres")
REQUESTS = int(os.environ.get("REQUESTS", "200"))
SIZE = int(os.environ.get("SIZE", "20"))
PLANS_FILE = os.environ.get("PLANS_FILE")
TOKEN = os.environ["TOKEN"]

TERMS = ["co", "pa", "ro", "coq", "quelicot", "papav rho", "pres fleur", "rose", "虞美人", "кот"]
LANGUAGES = {"fr": ["fra", "eng"], "de": ["deu", "eng"], "en": ["eng"], "zh": ["zho", "eng"]}

def psql(sql):
    return subprocess.run(
        ["docker", "exec", "-i", CONTAINER, "psql", "-U", "plantaludum", "-d", DB, "-v", "ON_ERROR_STOP=1", "-tA"],
        input=sql, capture_output=True, text=True, check=True,
    ).stdout

def literal(value):
    return "'" + value.replace("'", "''") + "'"

def like(value):
    return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

# Mirrors `searchMatching` of TaxonPersistenceAdapter: keep both in step.
def search_query(term, languages):
    row = psql(
        "SELECT plantaludum_unaccent(lower(regexp_replace(%s, '\\s+', ' ', 'g'))) || '|' || "
        "COALESCE(array_to_string(array_agg(m[1] ORDER BY ord), ' '), '') "
        "FROM regexp_matches(lower(plantaludum_unaccent(%s)), '[[:alnum:]]+', 'g') WITH ORDINALITY AS r(m, ord);"
        % (literal(term), literal(term))
    ).strip()
    whole, tokens = row.rsplit("|", 1)
    tokens = tokens.split(" ")
    ts_query = "to_tsquery('simple', %s)" % literal(" & ".join(t + ":*" for t in tokens))
    prefix = literal(like(whole) + "%")
    by_fragment = any(len(t) >= 3 for t in tokens)

    def matches(alias):
        if not by_fragment:
            return "%s.search_vector @@ %s" % (alias, ts_query)
        return " AND ".join(
            "%s.search_name LIKE %s ESCAPE '\\'" % (alias, literal("%" + like(t) + "%")) for t in tokens
        )

    def tier(alias):
        return (
            "CASE WHEN {a}.search_name = {w} THEN 0 WHEN {a}.search_name LIKE {p} ESCAPE '\\' THEN 1 "
            "WHEN {a}.search_vector @@ {q} THEN 2 ELSE 3 END"
        ).format(a=alias, w=literal(whole), p=prefix, q=ts_query)

    return f"""
WITH names AS (
    SELECT t.id, {tier("t")} AS tier, length(t.search_name) AS len
    FROM taxon t WHERE t.rank = 'species' AND {matches("t")}
    UNION ALL
    SELECT v.taxon_id, {tier("v")}, length(v.search_name)
    FROM taxon_vernacular_name v JOIN taxon t ON t.id = v.taxon_id AND t.rank = 'species'
    WHERE v.language IN ({", ".join(literal(l) for l in languages)}) AND {matches("v")}
), best AS (
    SELECT DISTINCT ON (id) id, tier, len FROM names ORDER BY id, tier, len
)
SELECT b.id, count(*) OVER () AS total FROM best b JOIN taxon t ON t.id = b.id
ORDER BY b.tier, b.len, lower(t.scientific_name_canonical), b.id LIMIT {SIZE}"""

def explain(query):
    plan = psql("EXPLAIN (ANALYZE, BUFFERS) " + query + ";")
    return float(re.search(r"Execution Time: ([0-9.]+) ms", plan).group(1)), plan

connection = http.client.HTTPConnection(BASE.hostname, BASE.port, timeout=60)

def request(term, language, preview):
    query = urllib.parse.urlencode({"q": term, "size": SIZE, "includePreview": str(preview).lower()})
    start = time.perf_counter()
    connection.request("GET", "/api/v1/taxons/search?" + query,
                       headers={"Authorization": "Bearer " + TOKEN, "Accept-Language": language})
    response = connection.getresponse()
    body = response.read()
    elapsed = (time.perf_counter() - start) * 1000
    if response.status != 200:
        sys.exit(f"HTTP {response.status} for q={term!r}: {body[:300]!r}")
    return elapsed, int(re.search(rb'"totalElements":(\d+)', body).group(1))

def percentile(values, ratio):
    ordered = sorted(values)
    return ordered[math.ceil(ratio * len(ordered)) - 1]

def get(path, language="fr"):
    connection.request("GET", path, headers={"Authorization": "Bearer " + TOKEN, "Accept-Language": language})
    response = connection.getresponse()
    body = response.read()
    if response.status != 200:
        sys.exit(f"HTTP {response.status} for {path}: {body[:300]!r}")
    return json.loads(body)

def images(term):
    page = get("/api/v1/taxons/search?" + urllib.parse.urlencode({"q": term, "size": 5}))
    start = time.perf_counter()
    statuses = {item["id"]: item["previewStatus"] for item in page["items"]}
    print(f"q={term!r}: " + " ".join(f"{i}={s}" for i, s in statuses.items()))
    pending = [i for i, s in statuses.items() if s == "PENDING"]
    final = {}
    while pending and time.perf_counter() - start < 60:
        time.sleep(0.25)
        for entry in get("/api/v1/observations/taxa/previews?" + urllib.parse.urlencode([("taxonIds", i) for i in pending])):
            if entry["previewStatus"] != "PENDING":
                final[entry["taxonId"]] = (entry["previewStatus"], time.perf_counter() - start)
        pending = [i for i in pending if i not in final]
    for taxon, (status, elapsed) in final.items():
        print(f"  {taxon} {status} after {elapsed:.1f} s")
    last = max((elapsed for _, elapsed in final.values()), default=0.0)
    print(f"{len(final)} queued taxa final after {last:.1f} s, {len(pending)} still PENDING")
    sys.exit(1 if pending or last > 6 else 0)

if os.environ.get("IMAGES_TERM"):
    images(os.environ["IMAGES_TERM"])

print("database " + DB + ": " + psql(
    "SELECT format('%s taxa, %s species, %s vernacular names, %s', (SELECT count(*) FROM taxon), "
    "(SELECT count(*) FROM taxon WHERE rank = 'species'), (SELECT count(*) FROM taxon_vernacular_name), "
    "pg_size_pretty(pg_database_size(current_database())));").strip())
print(f"{REQUESTS} requests per case, size {SIZE}; times in ms")
print("| term | lang | total | explain 1 | explain 2 | p50 preview | p95 preview | p50 none | p95 none |")
print("|---|---|---|---|---|---|---|---|---|")

worst = []
plans = open(PLANS_FILE, "w") if PLANS_FILE else None
for term in TERMS:
    for language, codes in LANGUAGES.items():
        query = search_query(term, codes)
        first, plan = explain(query)
        second, plan = explain(query)
        if plans:
            plans.write(f"=== {term} [{language}]\n{query}\n{plan}\n")
        cells = []
        for preview in (True, False):
            times = []
            for _ in range(REQUESTS):
                elapsed, total = request(term, language, preview)
                times.append(elapsed)
            cells += [percentile(times, 0.5), percentile(times, 0.95)]
            worst.append((percentile(times, 0.95), term, language, preview))
        print(f"| {term} | {language} | {total} | {first:.0f} | {second:.0f} | "
              + " | ".join(f"{c:.0f}" for c in cells) + " |", flush=True)

over = [w for w in worst if w[0] > 300]
print(f"worst p95: {max(worst)[0]:.0f} ms ({max(worst)[1]!r} {max(worst)[2]}); cases over 300 ms: {len(over)} of {len(worst)}")
sys.exit(1 if over else 0)
PYTHON
