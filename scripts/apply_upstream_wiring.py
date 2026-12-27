#!/usr/bin/env python3
"""Registers crates/bridge-mobile in FigCraft's workspace Cargo.toml and xtask/src/layers.rs."""

from pathlib import Path
import sys

def wire_cargo_toml(root: Path) -> None:
    cargo_toml = root / "Cargo.toml"
    text = cargo_toml.read_text(encoding="utf-8")
    entry = 'figcraft-bridge-mobile = { path = "crates/bridge-mobile" }'
    if entry not in text:
        anchor = 'figcraft-ui-egui = { path = "crates/ui-egui" }'
        if anchor not in text:
            sys.exit(f"Could not find anchor `{anchor}` in {cargo_toml}")
        text = text.replace(anchor, f"{anchor}\n{entry}", 1)
        cargo_toml.write_text(text, encoding="utf-8")
        print(f"Updated {cargo_toml}")
    else:
        print(f"Already wired: {cargo_toml}")

def wire_layers_rs(root: Path) -> None:
    layers_rs = root / "xtask" / "src" / "layers.rs"
    text = layers_rs.read_text(encoding="utf-8")
    entry = '    ("bridge-mobile", 6),'
    if entry not in text:
        anchor = '    ("ui-egui", 6),'
        if anchor not in text:
            sys.exit(f"Could not find anchor `{anchor}` in {layers_rs}")
        text = text.replace(anchor, f"{anchor}\n{entry}", 1)
        layers_rs.write_text(text, encoding="utf-8")
        print(f"Updated {layers_rs}")
    else:
        print(f"Already wired: {layers_rs}")

def main() -> None:
    root = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(".")
    wire_cargo_toml(root)
    wire_layers_rs(root)

if __name__ == "__main__":
    main()
