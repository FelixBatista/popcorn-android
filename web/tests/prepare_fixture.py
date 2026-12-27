#!/usr/bin/env python3
"""Prepara catálogo e vídeo sintéticos para testes sem rede."""

import argparse
import hashlib
from pathlib import Path
import shutil


ROOT = Path(__file__).resolve().parents[2]
CATALOG = Path(__file__).parent / "fixtures" / "catalog.json"
VIDEO = ROOT / "mobile" / "src" / "androidTest" / "assets" / "synthetic-playback.mp4"


def bencode(value):
    """Codifica os tipos usados pelo torrent v1 sintético."""
    if isinstance(value, bytes):
        return str(len(value)).encode("ascii") + b":" + value
    if isinstance(value, int):
        return b"i" + str(value).encode("ascii") + b"e"
    if isinstance(value, dict):
        return b"d" + b"".join(bencode(key) + bencode(value[key]) for key in sorted(value)) + b"e"
    raise TypeError(type(value))


def local_torrent(video: bytes) -> bytes:
    piece_size = 16_384
    hashes = b"".join(
        hashlib.sha1(video[offset:offset + piece_size]).digest()
        for offset in range(0, len(video), piece_size)
    )
    info = {
        b"length": len(video),
        b"name": b"video.mp4",
        b"piece length": piece_size,
        b"pieces": hashes,
    }
    return bencode({b"info": info})


def prepare(directory: Path) -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    destination = directory / "catalog.json"
    video = directory / "video.mp4"
    torrent = directory / "video.torrent"
    downloaded = directory / "data" / "downloads" / "video.mp4"
    alternative = directory / "video-alternativo.mp4"
    if any(path.exists() for path in (destination, video, alternative, torrent, downloaded)):
        raise FileExistsError("O destino já contém arquivos da fixture")
    shutil.copyfile(CATALOG, destination)
    shutil.copyfile(VIDEO, video)
    shutil.copyfile(VIDEO, alternative)
    torrent.write_bytes(local_torrent(video.read_bytes()))
    downloaded.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(video, downloaded)
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="Diretório de destino vazio")
    args = parser.parse_args()
    try:
        print(prepare(args.directory).resolve())
    except OSError as error:
        parser.exit(1, f"Erro ao preparar fixture. {error}\n")
