#!/usr/bin/env python3
"""Create the faculty submission from an explicit allowlist, never from the whole workspace."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parents[1]
destination = root / "S20250010275_2_DBMSProject_JDBC.zip"
files = [root / name for name in ("pom.xml", "README.md", ".gitignore")]
for directory, extensions in (("src", {".java", ".example"}),
                              ("docs", {".md", ".png"}),
                              ("scripts", {".py", ".sql"})):
    files.extend(path for path in (root / directory).rglob("*")
                 if path.is_file() and not path.is_symlink() and path.suffix in extensions
                 and path.name != "database.properties")
assert all(path.is_file() for path in files), "A required submission file is missing"
assert root / "docs/JDBC_Explanation.md" in files
assert root / "src/main/resources/database.properties.example" in files
with ZipFile(destination, "w", ZIP_DEFLATED) as archive:
    for path in sorted(set(files)):
        archive.write(path, Path("SquadSync-JDBC") / path.relative_to(root))
with ZipFile(destination) as archive:
    names = archive.namelist()
    assert not any(Path(name).name == "database.properties" for name in names)
    assert not any("/target/" in name or "/.m2/" in name or name.endswith(".class") for name in names)
    assert archive.testzip() is None
print(f"Created {destination.name}: {len(names)} files, {destination.stat().st_size:,} bytes")
