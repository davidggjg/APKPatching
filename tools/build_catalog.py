#!/usr/bin/env python3
"""Ranks which patch source is best for every app and writes catalog/catalog.json.

The data comes from the public Patch Bundle Registry (https://patch-bundles.jmancentral.com), which
loads every bundle and lists its patches. The ranking is metadata only: nobody can run every patch
of every source each week. What counts, for one app and one source:

  * how many patches the source has for the app
  * how many people trust it (stars, on a log scale)
  * how fresh its last release is
  * whether it specialises in the app rather than touching hundreds of apps in passing

Left out: bundles the engine cannot load, sources nobody maintains, duplicates of another source,
sources that are mostly about unlocking paid subscriptions, and the packages in catalog/exclude.txt.
Any source can still be added in the app by its address.
"""
import concurrent.futures
import datetime
import json
import math
import pathlib
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API = "https://patch-bundles.api.jmancentral.com"
ROOT = pathlib.Path(__file__).resolve().parent.parent
OUTPUT = ROOT / "catalog" / "catalog.json"
OFFICIAL = {"github.com/morpheapp/morphe-patches"}
MIN_STARS = 40
MAX_AGE_DAYS = 150
MAX_SOURCES_PER_APP = 5
PAYWALL = re.compile(r"(unlock|enable|bypass|spoof|crack|activate).{0,24}(premium|\bpro\b|plus|vip|gold|subscri|paid|licen[cs]e|member)"
                     r"|pairip|licen[cs]e check|(premium|\bpro\b).{0,12}(unlock|features)", re.I)
MAX_PAYWALL_SHARE = 0.34


def get(path, **query):
    url = f"{API}{path}?{urllib.parse.urlencode(query)}"
    request = urllib.request.Request(url, headers={"User-Agent": "catalog-builder", "Accept": "application/json"})
    for attempt in range(5):
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            if error.code not in (429, 500, 502, 503) or attempt == 4:
                raise
            time.sleep(float(error.headers.get("Retry-After") or 2 ** attempt))
        except (urllib.error.URLError, TimeoutError):
            if attempt == 4:
                raise
            time.sleep(2 ** attempt)


def pages(path, **query):
    first = get(path, limit=100, offset=0, **query)
    offsets = range(100, min(first["total"], 10_000), 100)
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        rest = pool.map(lambda offset: get(path, limit=100, offset=offset, **query)["data"], offsets)
        return first["data"] + [item for page in rest for item in page]


def patches_of(bundle, generation):
    found, cursor = [], 0
    while cursor is not None:
        page = get("/catalog/patches", bundle_id=bundle["id"], generation=generation, limit=100,
                   page_cursor=cursor, compact="true", include_unverified="true")
        found += page["rows"]
        cursor = page.get("next_cursor")
    return found


def is_gone(url):
    """Whether the file behind [url] was deleted. A server that is merely busy does not count."""
    request = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "catalog-builder"})
    try:
        urllib.request.urlopen(request, timeout=30).close()
    except urllib.error.HTTPError as error:
        return error.code in (404, 410)
    except (urllib.error.URLError, TimeoutError):
        pass
    return False


def key_of(url):
    return url.split("://", 1)[1].lower().removesuffix(".git").rstrip("/")


def main():
    today = datetime.datetime.now(datetime.timezone.utc)
    excluded = {line.strip() for line in (ROOT / "catalog" / "exclude.txt").read_text().splitlines()
                if line.strip() and not line.startswith("#")}

    def is_excluded(package):
        return any(re.fullmatch(pattern, package, re.I) for pattern in excluded)

    generation = get("/health")["generation"]
    candidates = {}
    for bundle in pages("/bundles", channel="stable", ecosystem="morphe"):
        source = bundle["source"]
        meta = source.get("source_metadatum") or {}
        released = datetime.datetime.fromisoformat(bundle["created_at"].replace("Z", "+00:00"))
        if released.tzinfo is None:
            released = released.replace(tzinfo=datetime.timezone.utc)
        age = (today - released).days
        official = key_of(source["url"]) in OFFICIAL
        if not official and ((meta.get("repo_stars") or 0) < MIN_STARS or age > MAX_AGE_DAYS or meta.get("is_repo_archived")):
            continue
        if not bundle["packages"] or not bundle["download_url"].endswith(".mpp"):
            continue
        entry = {"bundle": bundle, "url": source["url"], "meta": meta, "age": age, "official": official}
        # A renamed repository is listed twice. The one its files are downloaded from is the real one
        genuine = key_of(bundle["download_url"]).startswith(key_of(source["url"]) + "/")
        known = candidates.get(bundle["file_hash"])
        if known is None or genuine:
            candidates[bundle["file_hash"]] = entry

    entries = list(candidates.values())
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        gone = list(pool.map(lambda entry: is_gone(entry["bundle"]["download_url"]), entries))
    entries = [entry for entry, deleted in zip(entries, gone) if not deleted]
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        for entry, patches in zip(entries, pool.map(lambda e: patches_of(e["bundle"], generation), entries)):
            entry["patches"] = patches

    sources, apps, about = [], {}, {}
    for entry in sorted(entries, key=lambda e: (not e["official"], -(e["meta"].get("repo_stars") or 0))):
        patches, meta = entry["patches"], entry["meta"]
        paywall = sum(1 for p in patches if PAYWALL.search(f"{p.get('name') or ''}")) / max(1, len(patches))
        if not patches or paywall > MAX_PAYWALL_SHARE and not entry["official"]:
            print(f"skip {entry['url']}: {len(patches)} patches, {paywall:.0%} about paid features", file=sys.stderr)
            continue
        per_app = {}
        for patch in patches:
            for package in patch.get("packages") or []:
                name = package.get("name") or package.get("package_name")
                if not name or is_excluded(name):
                    continue
                shown = package.get("app_name")
                if shown and shown != name:
                    about.setdefault(name, {"name": short_name(shown), "icon": package.get("icon_url")})
                per_app.setdefault(name, {"patches": 0, "versions": set()})
                per_app[name]["patches"] += 1
                version = package.get("version") or package.get("versions")
                per_app[name]["versions"].update([version] if isinstance(version, str) else version or [])
        if not per_app:
            continue
        index = len(sources)
        stars = meta.get("repo_stars") or 0
        sources.append({
            "url": entry["url"],
            "name": (meta.get("repo_name") or entry["url"].rsplit("/", 1)[1]),
            "owner": meta.get("owner_name") or "",
            "description": (meta.get("repo_description") or "").strip()[:200],
            "icon": entry["bundle"].get("icon_url") or entry["bundle"].get("owner_avatar_url"),
            "stars": stars,
            "version": entry["bundle"]["version"].removeprefix("v"),
            "released": entry["bundle"]["created_at"][:10],
            "patches": len(patches),
            "official": entry["official"],
        })
        for package, found in per_app.items():
            score = (2.2 * math.log2(1 + found["patches"]) + 1.0 * math.log2(1 + stars)
                     + 4.0 * math.exp(-entry["age"] / 45) + 3.0 / math.sqrt(len(per_app)) + (4.0 if entry["official"] else 0))
            apps.setdefault(package, []).append({
                "source": index, "patches": found["patches"], "score": round(score, 1),
                "versions": sorted(found["versions"], key=version_key, reverse=True)[:6],
            })

    result = []
    for package, ranked in apps.items():
        ranked.sort(key=lambda item: -item["score"])
        if package not in about:  # Not an app anyone would recognise
            continue
        result.append({"package": package, **about[package], "sources": ranked[:MAX_SOURCES_PER_APP]})
    result.sort(key=lambda app: -app["sources"][0]["score"])

    used = sorted({item["source"] for app in result for item in app["sources"]})
    renumbered = {old: new for new, old in enumerate(used)}
    for app in result:
        for item in app["sources"]:
            item["source"] = renumbered[item["source"]]
    catalog = {"generated": today.strftime("%Y-%m-%d"), "sources": [sources[i] for i in used], "apps": result,
               "excluded": sorted(excluded)}
    if len(result) < 50:
        sys.exit(f"Only {len(result)} apps, which looks like a broken registry. Keeping the old catalog.")
    OUTPUT.write_text(json.dumps(catalog, ensure_ascii=False, separators=(",", ":")) + "\n")
    print(f"{len(result)} apps from {len(used)} sources, {OUTPUT.stat().st_size // 1024} KB", file=sys.stderr)


def short_name(name):
    """Drops the slogan stores put behind the name, as in "TickTick:To Do List & Calendar"."""
    head = re.split(r"\s+[-–—|‧·:]\s*|\s*[:：|]\s*|[-–]\s+", name.strip(), maxsplit=1)[0].strip(" ®™")
    return head if len(head) >= 2 else name.strip()


def version_key(version):
    return [int(part) if part.isdigit() else 0 for part in re.split(r"[^0-9]+", version)]


if __name__ == "__main__":
    main()
