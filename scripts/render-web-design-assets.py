#!/usr/bin/env python3
"""Render the web design SVGs for Android and desktop with librsvg and Cairo."""

import ctypes
import ctypes.util
from pathlib import Path


class Rectangle(ctypes.Structure):
    _fields_ = [(name, ctypes.c_double) for name in ("x", "y", "width", "height")]


def load_library(name):
    path = ctypes.util.find_library(name)
    if not path:
        raise RuntimeError(f"Missing library: {name}")
    return ctypes.CDLL(path)


def render_assets():
    root = Path(__file__).resolve().parents[1]
    source = root / "docs" / "design-assets"
    destination = root / "base" / "src" / "main" / "res" / "drawable-nodpi"
    destination.mkdir(parents=True, exist_ok=True)
    svg, cairo, gobject = (load_library(name) for name in ("rsvg-2", "cairo", "gobject-2.0"))
    pointer = ctypes.c_void_p
    svg.rsvg_handle_new_from_file.argtypes = [ctypes.c_char_p, pointer]
    svg.rsvg_handle_new_from_file.restype = pointer
    svg.rsvg_handle_render_document.argtypes = [pointer, pointer, ctypes.POINTER(Rectangle), pointer]
    svg.rsvg_handle_render_document.restype = ctypes.c_int
    cairo.cairo_image_surface_create.argtypes = [ctypes.c_int, ctypes.c_int, ctypes.c_int]
    cairo.cairo_image_surface_create.restype = pointer
    cairo.cairo_create.argtypes = [pointer]
    cairo.cairo_create.restype = pointer
    cairo.cairo_surface_write_to_png.argtypes = [pointer, ctypes.c_char_p]
    cairo.cairo_surface_write_to_png.restype = ctypes.c_int
    cairo.cairo_destroy.argtypes = [pointer]
    cairo.cairo_surface_destroy.argtypes = [pointer]
    gobject.g_object_unref.argtypes = [pointer]

    for name, width, height in (("feature-art", 1600, 624), ("mark", 192, 192)):
        handle = svg.rsvg_handle_new_from_file(str(source / f"{name}.svg").encode(), None)
        if not handle:
            raise RuntimeError(f"Cannot load {name}.svg")
        # Cairo format 0 is ARGB32.
        surface = cairo.cairo_image_surface_create(0, width, height)
        context = cairo.cairo_create(surface)
        try:
            viewport = Rectangle(0, 0, width, height)
            if not svg.rsvg_handle_render_document(handle, context, ctypes.byref(viewport), None):
                raise RuntimeError(f"Cannot render {name}.svg")
            output = destination / ("web_" + name.replace("-", "_") + ".png")
            if cairo.cairo_surface_write_to_png(surface, str(output).encode()):
                raise RuntimeError(f"Cannot write {output}")
        finally:
            cairo.cairo_destroy(context)
            cairo.cairo_surface_destroy(surface)
            gobject.g_object_unref(handle)


if __name__ == "__main__":
    render_assets()
