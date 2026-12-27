#!/usr/bin/env python3
"""Publish the offline edition's in-app notice as a self-contained HTML page."""

import argparse
from html import escape
from pathlib import Path
import re


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "variants/offline/privacy.txt"
OUTPUT = ROOT / "publication/privacy.html"


def paragraph(text):
    def link(match):
        url = match.group()
        return f'<a href="{url}" rel="noreferrer">{url}</a>'

    return "<p>" + re.sub(r"https://\S+", link, escape(text)) + "</p>"


def render(text):
    title, edition, *sections = text.strip().split("\n\n")
    body = []
    for section in sections:
        heading, content = section.split("\n", 1)
        body.append(f"<h2>{escape(heading)}</h2>")
        body.extend(paragraph(line) for line in content.splitlines())
    return f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>{escape(title)} · {escape(edition)}</title>
<style>
  :root {{ color-scheme: light dark; background: #fcfaf6; color: #242423; }}
  body {{ margin: 0 auto; max-width: 64ch; padding: 3rem 1.25rem 5rem;
          font: 1.125rem/1.6 system-ui, sans-serif; overflow-wrap: anywhere; }}
  header {{ border-bottom: 1px solid; padding-bottom: 1rem; }}
  h1 {{ font: bold clamp(2rem, 6vw, 3rem)/1.1 Georgia, serif; margin: 0; }}
  h2 {{ font-size: 1.2em; line-height: 1.3; margin: 2rem 0 0; }}
  p {{ margin: .6rem 0; }}
  a {{ color: #155950; text-underline-offset: .15em; }}
  @media (prefers-color-scheme: dark) {{
    :root {{ background: #21211f; color: #f5f2eb; }}
    a {{ color: #8ad9ce; }}
  }}
</style>
</head>
<body>
<main>
<header>
<h1>{escape(title)}</h1>
{paragraph(edition)}
</header>
{chr(10).join(body)}
</main>
</body>
</html>
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="fail if the page is stale")
    args = parser.parse_args()
    page = render(SOURCE.read_text(encoding="utf-8")).encode("utf-8")
    if args.check:
        if not OUTPUT.is_file() or OUTPUT.read_bytes() != page:
            parser.exit(1, "Run python3 tools/render-policy.py to refresh publication/privacy.html\n")
    else:
        OUTPUT.parent.mkdir(parents=True, exist_ok=True)
        OUTPUT.write_bytes(page)


if __name__ == "__main__":
    main()
