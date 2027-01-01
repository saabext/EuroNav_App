"""A játék képeihez használt GDeflate oda-vissza próbája: python3 gdeflate_proba.py <libdeflate>"""
import ctypes, random, sys

lib = ctypes.CDLL(sys.argv[1])


class InPage(ctypes.Structure):
    _fields_ = [("data", ctypes.c_void_p), ("nbytes", ctypes.c_size_t)]


class OutPage(ctypes.Structure):
    _fields_ = [("data", ctypes.c_void_p), ("nbytes", ctypes.c_size_t)]


lib.libdeflate_alloc_gdeflate_compressor.restype = ctypes.c_void_p
lib.libdeflate_alloc_gdeflate_decompressor.restype = ctypes.c_void_p
lib.libdeflate_gdeflate_compress_bound.restype = ctypes.c_size_t
lib.libdeflate_gdeflate_compress_bound.argtypes = [ctypes.c_void_p, ctypes.c_size_t, ctypes.POINTER(ctypes.c_size_t)]
lib.libdeflate_gdeflate_compress.restype = ctypes.c_size_t
lib.libdeflate_gdeflate_compress.argtypes = [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_size_t, ctypes.POINTER(OutPage), ctypes.c_size_t]
lib.libdeflate_gdeflate_decompress.argtypes = [ctypes.c_void_p, ctypes.POINTER(InPage), ctypes.c_size_t, ctypes.c_void_p, ctypes.c_size_t,
                                               ctypes.POINTER(ctypes.c_size_t)]
random.seed(1)
text = bytes(random.choice(b"euronav terkep") for _ in range(60000))
packer = lib.libdeflate_alloc_gdeflate_compressor(6)
pages = ctypes.c_size_t()
bound = lib.libdeflate_gdeflate_compress_bound(packer, len(text), ctypes.byref(pages))
buffer = ctypes.create_string_buffer(bound)
out = OutPage(ctypes.cast(buffer, ctypes.c_void_p), bound)
assert pages.value == 1 and lib.libdeflate_gdeflate_compress(packer, text, len(text), ctypes.byref(out), 1)
result, size = ctypes.create_string_buffer(len(text)), ctypes.c_size_t()
page = InPage(out.data, out.nbytes)
code = lib.libdeflate_gdeflate_decompress(lib.libdeflate_alloc_gdeflate_decompressor(), ctypes.byref(page), 1, result, len(text), ctypes.byref(size))
assert code == 0 and size.value == len(text) and result.raw == text, code
print(f"GDeflate rendben: {len(text)} -> {out.nbytes} bájt")
