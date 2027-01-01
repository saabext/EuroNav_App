using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using TsMap;
using TsMap.FileSystem.libdeflate;

namespace EuroNavExport
{
    /// <summary>
    /// A ts-map „Generate Tile Map” műveletének parancssori megfelelője: térképképek, TileMapInfo.json, Cities.json,
    /// Overlays.json. Ugyanazt rajzolja, de egyszerre sok képnyi területet, ezért sokkal gyorsabb.
    /// </summary>
    internal static class TileImages
    {
        private const int TileSize = 256;
        private const int Padding = 500;

        /// <summary>Ennyi képet rajzolunk egyben, soronként és oszloponként.</summary>
        private const int Block = 8;

        private const RenderFlags Layers = RenderFlags.All & ~RenderFlags.TextOverlay;

        /// <summary>A rajzoló a kép méretéből számolja a betűméretet: mindig egyetlen kép méretét kell látnia.</summary>
        public static Rectangle? SizeForZoom;

        /// <summary>A ts-map rajzolójába fordításkor beillesztett hívás (build.sh).</summary>
        public static Rectangle ZoomClip(Rectangle clip) => SizeForZoom ?? clip;

        public static string Write(TsMapper mapper, string folder, int lastLevel)
        {
            Directory.CreateDirectory(folder);
            mapper.ExportInfo(ExportFlags.CityList | ExportFlags.CityLocalizedNames | ExportFlags.OverlayList, folder);

            float width = mapper.maxX - mapper.minX + Padding * 2, height = mapper.maxZ - mapper.minZ + Padding * 2;
            var side = Math.Max(width, height);
            var left = mapper.minX - Padding - (side - width) / 2;
            var top = mapper.minZ - Padding - (side - height) / 2;
            JsonHelper.SaveTileMapInfo(folder, left, left + side, top, top + side, 0, lastLevel);

            var renderer = new TsMapRenderer(mapper);
            var palette = new Logos.SimplePalette();
            var background = ((SolidBrush) palette.Background).Color.ToArgb();
            var blank = BlankTile(palette.Background);
            SizeForZoom = new Rectangle(0, 0, TileSize, TileSize);
            int drawn = 0, empty = 0;
            var watch = System.Diagnostics.Stopwatch.StartNew();
            try
            {
                for (var z = 0; z <= lastLevel; z++)
                {
                    var count = 1 << z;
                    var scale = TileSize * count / side;
                    var block = Math.Min(Block, count);
                    for (var x = 0; x < count; x++) Directory.CreateDirectory(Path.Combine(folder, "Tiles", z.ToString(), x.ToString()));
                    for (var bx = 0; bx < count; bx += block)
                    for (var by = 0; by < count; by += block)
                    {
                        using (var image = new Bitmap(block * TileSize, block * TileSize, PixelFormat.Format32bppArgb))
                        {
                            using (var g = Graphics.FromImage(image))
                                renderer.Render(g, new Rectangle(0, 0, image.Width, image.Height), scale,
                                    new PointF(left + TileSize / scale * bx, top + TileSize / scale * by), palette, Layers);
                            var used = UsedTiles(image, block, background);
                            for (var x = 0; x < block; x++)
                            for (var y = 0; y < block; y++)
                            {
                                var path = Path.Combine(folder, "Tiles", z.ToString(), (bx + x).ToString(), by + y + ".png");
                                if (!used[x, y])
                                {
                                    File.WriteAllBytes(path, blank);
                                    empty++;
                                    continue;
                                }
                                using (var tile = image.Clone(new Rectangle(x * TileSize, y * TileSize, TileSize, TileSize), image.PixelFormat))
                                    tile.Save(path, ImageFormat.Png);
                                drawn++;
                            }
                        }
                    }
                    Console.WriteLine($"  nagyítás {z}/{lastLevel}: kész ({watch.Elapsed.TotalMinutes:F1} perc)");
                }
            }
            finally
            {
                SizeForZoom = null;
            }
            return $"{drawn} térképkép, {empty} üres";
        }

        private static byte[] BlankTile(Brush background)
        {
            using (var image = new Bitmap(TileSize, TileSize, PixelFormat.Format32bppArgb))
            using (var memory = new MemoryStream())
            {
                using (var g = Graphics.FromImage(image)) g.FillRectangle(background, 0, 0, TileSize, TileSize);
                image.Save(memory, ImageFormat.Png);
                return memory.ToArray();
            }
        }

        private static bool[,] UsedTiles(Bitmap image, int block, int background)
        {
            var used = new bool[block, block];
            var data = image.LockBits(new Rectangle(0, 0, image.Width, image.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            try
            {
                var row = new int[image.Width];
                for (var y = 0; y < image.Height; y++)
                {
                    Marshal.Copy(data.Scan0 + y * data.Stride, row, 0, row.Length);
                    for (var x = 0; x < block; x++)
                    {
                        if (used[x, y / TileSize]) continue;
                        for (var i = x * TileSize; i < (x + 1) * TileSize; i++)
                        {
                            if (row[i] == background) continue;
                            used[x, y / TileSize] = true;
                            break;
                        }
                    }
                }
            }
            finally
            {
                image.UnlockBits(data);
            }
            return used;
        }

        /// <summary>A játék archívumait és képeit kicsomagoló könyvtár próbája; hibánál kivétel, mielőtt a hosszú munka elindulna.</summary>
        public static void CheckLibrary()
        {
            byte[] packed = { 0x78, 0xda, 0x4b, 0x2d, 0x2d, 0xca, 0xcf, 0x4b, 0x2c, 0x03, 0x00, 0x0c, 0x00, 0x03, 0x01 };
            var text = new byte[7];
            var zlib = LibdeflateWrapper.libdeflate_alloc_decompressor();
            var result = LibdeflateWrapper.libdeflate_zlib_decompress(zlib, packed, (UIntPtr) packed.Length, text, (UIntPtr) text.Length, out _);
            LibdeflateWrapper.libdeflate_free_decompressor(zlib);
            var images = LibdeflateWrapper.libdeflate_alloc_gdeflate_decompressor();
            if (result != libdeflate_result.LIBDEFLATE_SUCCESS || System.Text.Encoding.ASCII.GetString(text) != "euronav" || images == IntPtr.Zero)
                throw new InvalidOperationException("A kicsomagoló könyvtár (libdeflate) nem működik: " + result);
            LibdeflateWrapper.libdeflate_free_gdeflate_decompressor(images);
        }
    }
}
