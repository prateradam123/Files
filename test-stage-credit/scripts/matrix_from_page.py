#!/usr/bin/env python3
"""Pull the campaign matrix out of a saved copy of the tracker page and write it as matrix.md.

Usage:
    python3 matrix_from_page.py <saved-page.md> <working-folder>

Save the tracker page's text to a file first, with whatever tool reaches the page. This finds the
table whose header row has "App" and "unit" in it, copies it cell for cell (the "Claimed by" column
included), and writes it to <working-folder>/matrix.md, which next_items.py reads. It also prints any
row of the page's Controls table as "name: value" lines, to compare with campaign.md.

It stops, and writes nothing, when:
    the working folder does not exist
    the page has no matrix table, or more than one table with App and unit columns (delete the old copy)
    a stage cell holds something that is not one of the campaign's words (it prints the cells; fix the
    page, then pull again)

An existing matrix.md is first copied to matrix.md.bak, and any claim in it that the page does not
have is printed: it was written locally and never reached the page.
"""
import signal
signal.signal(signal.SIGPIPE, signal.SIG_DFL)  # exit quietly when piped into head
import pathlib
import shutil
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import next_items  # noqa: E402  (shares the word list and the cell reader)


def tables(text):
    block = []
    for line in text.splitlines() + [""]:
        if line.strip().startswith("|"):
            block.append(line.rstrip())
        elif block:
            yield block
            block = []


def cells(row):
    return [c.strip() for c in row.strip().strip("|").split("|")]


def main():
    if len(sys.argv) != 3 or sys.argv[1] in ("-h", "--help"):
        print(__doc__)
        sys.exit(0 if len(sys.argv) > 1 and sys.argv[1] in ("-h", "--help") else 2)
    source, folder = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    if not source.is_file():
        sys.exit(f"The saved page {source} does not exist.")
    if not folder.is_dir():
        sys.exit(f"The working folder {folder} does not exist. Create it, or give the campaign's folder.")
    page = source.read_text(encoding="utf-8-sig")
    matrices, controls = [], None
    for table in tables(page):
        header = [c.lower() for c in cells(table[0])]
        if "app" in header and "unit" in header:
            matrices.append(table)
        elif header and header[0] in ("setting", "control") or (len(header) >= 2 and header[1] == "value"):
            controls = table
    if not matrices:
        sys.exit("No matrix found: the page has no table with App and unit columns.")
    if len(matrices) > 1:
        sys.exit(f"{len(matrices)} tables on the page have App and unit columns, so it is not clear which is the matrix. "
                 "Remove the old copy from the page (or from the saved text) and pull again. Nothing was written.")
    matrix = matrices[0]

    # Every stage cell must be a word the campaign understands, or the picker would act on a guess.
    header = [next_items.clean_text(c).lower() for c in cells(matrix[0])]
    colmap = next_items.stage_columns(header)
    bad = []
    for row in matrix[2:]:
        row_cells = cells(row)
        if set("".join(row_cells)) <= set("-: "):
            continue
        record = dict(zip(header, row_cells))
        for stage, column in colmap.items():
            if next_items.state_of(record.get(column, "")) is None:
                bad.append((record.get("app", "?"), stage, record.get(column, "")))
    if bad:
        print(f"Not written: {len(bad)} stage cell(s) on the page are not one of {', '.join(next_items.WORDS)} or blank:",
              file=sys.stderr)
        for app, stage, cell in bad:
            print(f"  {next_items.clean_text(app)} / {stage}: {cell!r}")
        sys.exit(1)

    out = folder / "matrix.md"
    if out.exists():
        old_claims = {}
        try:
            old_rows, _columns = next_items.read_table(out)
            old_claims = {app: (r.get("claimed by") or r.get("claim") or "").strip() for app, r in old_rows.items()}
        except (OSError, UnicodeDecodeError):
            pass
        shutil.copyfile(out, folder / "matrix.md.bak")
        new_text = "\n".join(matrix)
        lost = [f"{app}: {claim}" for app, claim in old_claims.items() if claim.strip("- ") and claim not in new_text]
        print(f"kept the previous matrix.md as {folder / 'matrix.md.bak'}")
        if lost:
            print("claims in the old matrix.md that the page does not have (never written to the page, or since cleared):")
            for item in lost:
                print(f"  {item}")
    out.write_text("# Test-credit campaign (copied from the tracker page)\n\n" + "\n".join(matrix) + "\n", encoding="utf-8")
    print(f"wrote {out} with {len(matrix) - 2} app rows")
    if controls:
        print("controls on the page:")
        for row in controls[2:]:
            row_cells = cells(row)
            if len(row_cells) >= 2:
                print(f"  {row_cells[0].strip('`')}: {row_cells[1].strip('`')}")


if __name__ == "__main__":
    main()
