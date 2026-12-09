"""Stage only the selected release jar and its two pinned runtime dependencies."""
import hashlib
import json
import pathlib
import shutil
import zipfile

root = pathlib.Path(__file__).resolve().parents[1]
destination = root / "build/playtest-client"
mods = destination / "mods"
mods.mkdir(parents=True, exist_ok=True)
notices = []
for jar in mods.glob("*.jar"):
    with zipfile.ZipFile(jar) as archive:
        info = json.loads(archive.read("fabric.mod.json"))
        if info["id"] not in {"sharedworld", "fabric-api", "e4mc", "e4mc_minecraft"}:
            raise RuntimeError(f"Unexpected client mod: {info['id']}")
        notices.append({"file": jar.name, "id": info["id"], "version": info["version"],
                        "license": info.get("license"), "contact": info.get("contact"),
                        "sha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
                        "minecraft": info.get("depends", {}).get("minecraft")})
if len(notices) != 3:
    raise RuntimeError("Expected exactly SharedWorld, e4mc and Fabric API")
for name in ("Set-Backend-Address.ps1", "Set-Backend-Address.cmd"):
    shutil.copyfile(root / "scripts/playtest" / name, destination / name)
shutil.copyfile(root / "docs/e4mc-playtest.md", destination / "README.md")
(destination / "THIRD-PARTY-MODS.json").write_text(json.dumps(notices, indent=2) + "\n", encoding="utf-8")
hashes = [f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.relative_to(destination).as_posix()}"
          for p in sorted(destination.rglob("*")) if p.is_file() and p.name != "SHA256SUMS.txt"]
(destination / "SHA256SUMS.txt").write_text("\n".join(hashes) + "\n", encoding="utf-8")
