using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using Newtonsoft.Json.Linq;
using TsMap;
using TsMap.Map.Overlays;

namespace EuroNavExport
{
    /// <summary>
    /// Cégikonok a telepített cégcserélő modból (logos.bin), és a térképképekre rajzolt gyári ikonok eltüntetése.
    /// </summary>
    internal static class Logos
    {
        private const string IconFolder = "material/ui/company/small";
        private const int TileSize = 256;

        /// <summary>Ennél kisebb nagyításon a logó csak néhány képpontos folt.</summary>
        private const int FirstLevel = 5;

        internal sealed class SimplePalette : MapPalette
        {
            public SimplePalette()
            {
                // A ts-map alapszínei (TsMap.Canvas/SimpleMapPalette.cs).
                Background = new SolidBrush(Color.FromArgb(72, 78, 102));
                Road = Brushes.White;
                PrefabRoad = Brushes.White;
                PrefabLight = new SolidBrush(Color.FromArgb(236, 203, 153));
                PrefabDark = new SolidBrush(Color.FromArgb(225, 163, 56));
                PrefabGreen = new SolidBrush(Color.FromArgb(170, 203, 150)); // TODO: Check if green has a specific z-index

                CityName = Brushes.LightCoral;

                FerryLines = new SolidBrush(Color.FromArgb(80, 255, 255, 255));

                Error = Brushes.LightCoral;
            }
        }

        /// <summary>A mod gyökérmappája: amelyikben a legtöbb cégikon van.</summary>
        public static string FindMod(string gameDir)
        {
            var workshop = Path.GetFullPath(Path.Combine(gameDir, "..", "..", "workshop", "content", "227300"));
            if (!Directory.Exists(workshop)) return null;
            string best = null;
            var most = 20;
            foreach (var item in Directory.GetDirectories(workshop))
            foreach (var root in new[] { item }.Concat(Directory.GetDirectories(item)))
            {
                var icons = Path.Combine(root, "material", "ui", "company", "small");
                if (!Directory.Exists(icons)) continue;
                var count = Directory.GetFiles(icons, "*.tobj").Length;
                if (count > most) (best, most) = (root, count);
            }
            return best;
        }

        /// <summary>A mod ikonjai archívumként, hogy a játék fájljait felülírják.</summary>
        public static string PackIcons(string modRoot)
        {
            var target = Path.Combine(Path.GetTempPath(), "euronav_logok.zip");
            File.Delete(target);
            using (var zip = ZipFile.Open(target, ZipArchiveMode.Create))
                foreach (var file in Directory.GetFiles(Path.Combine(modRoot, "material", "ui", "company", "small")))
                    zip.CreateEntryFromFile(file, IconFolder + "/" + Path.GetFileName(file).ToLowerInvariant());
            return target;
        }

        public static string WriteIcons(TsMapper mapper, string path)
        {
            var icons = new SortedDictionary<string, byte[]>(StringComparer.Ordinal);
            foreach (var overlay in Companies(mapper))
            {
                if (icons.ContainsKey(overlay.OverlayName)) continue;
                using (var memory = new MemoryStream())
                {
                    overlay.GetBitmap().Save(memory, ImageFormat.Png);
                    icons[overlay.OverlayName] = memory.ToArray();
                }
            }
            using (var file = File.Create(path))
            using (var zip = new GZipStream(file, CompressionLevel.Optimal))
            {
                void Int(int v) => zip.Write(new[] { (byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v }, 0, 4);
                zip.Write(Encoding.ASCII.GetBytes("ENLO"), 0, 4);
                Int(1);
                Int(icons.Count);
                foreach (var icon in icons)
                {
                    var name = Encoding.UTF8.GetBytes(icon.Key);
                    zip.Write(new[] { (byte) (name.Length >> 8), (byte) name.Length }, 0, 2);
                    zip.Write(name, 0, name.Length);
                    Int(icon.Value.Length);
                    zip.Write(icon.Value, 0, icon.Value.Length);
                }
            }
            return $"{icons.Count} cégikon";
        }

        private static List<MapOverlay> Companies(TsMapper mapper) => mapper.OverlayManager.GetOverlays()
            .Where(o => o.OverlayType == OverlayType.Company && o.GetBitmap() != null).ToList();

        /// <summary>
        /// A logók helyét a logó nélkül újrarajzolt térképpel tölti ki. A kép többi része érintetlen;
        /// az eredeti képek a [backup] mappába kerülnek, és ismételt futtatáskor azokból indul ki.
        /// </summary>
        public static string CleanTiles(TsMapper mapper, string tilesRoot, string backup, bool force)
        {
            var info = JObject.Parse(File.ReadAllText(Path.Combine(tilesRoot, "TileMapInfo.json")));
            float Value(string name)
            {
                var token = info.Descendants().OfType<JProperty>().First(p => p.Name.Equals(name, StringComparison.OrdinalIgnoreCase));
                return (float) token.Value;
            }
            float x1 = Value("x1"), x2 = Value("x2"), y1 = Value("y1");
            var lastLevel = (int) Value("maxZoom");
            var images = Directory.Exists(Path.Combine(tilesRoot, "Tiles")) ? Path.Combine(tilesRoot, "Tiles") : tilesRoot;
            var companies = Companies(mapper);
            var renderer = new TsMapRenderer(mapper);
            var palette = new SimplePalette();
            int done = 0, different = 0, missing = 0;

            Bitmap Redraw(float scale, int tx, int ty)
            {
                var clean = new Bitmap(TileSize, TileSize, PixelFormat.Format32bppArgb);
                using (var g = Graphics.FromImage(clean))
                    renderer.Render(g, new Rectangle(0, 0, TileSize, TileSize), scale,
                        new PointF(x1 + TileSize / scale * tx, y1 + TileSize / scale * ty), palette,
                        RenderFlags.All & ~RenderFlags.TextOverlay);
                return clean;
            }

            for (var z = FirstLevel; z <= lastLevel; z++)
            {
                var scale = TileSize * (float) Math.Pow(2, z) / (x2 - x1);
                var areas = new Dictionary<(int, int), List<Rectangle>>();
                foreach (var company in companies)
                {
                    var bitmap = company.GetBitmap();
                    var left = (company.Position.X - bitmap.Width / 2f - x1) * scale;
                    var top = (company.Position.Y - bitmap.Height / 2f - y1) * scale;
                    // Egy képpont ráhagyás az élsimítás miatt.
                    var box = Rectangle.FromLTRB((int) Math.Floor(left) - 1, (int) Math.Floor(top) - 1,
                        (int) Math.Ceiling(left + bitmap.Width * scale) + 1, (int) Math.Ceiling(top + bitmap.Height * scale) + 1);
                    for (var tx = Floor(box.Left); tx <= Floor(box.Right - 1); tx++)
                    for (var ty = Floor(box.Top); ty <= Floor(box.Bottom - 1); ty++)
                    {
                        var part = Rectangle.Intersect(box, new Rectangle(tx * TileSize, ty * TileSize, TileSize, TileSize));
                        part.Offset(-tx * TileSize, -ty * TileSize);
                        if (!areas.TryGetValue((tx, ty), out var list)) areas[(tx, ty)] = list = new List<Rectangle>();
                        list.Add(part);
                    }
                }

                // Előbb próba: ha más beállítással készült a térkép, nem nyúlunk a képekhez.
                if (z == FirstLevel && !force)
                {
                    int same = 0, all = 0;
                    foreach (var area in areas.Where((_, i) => i % Math.Max(1, areas.Count / 20) == 0))
                    {
                        var (tx, ty) = area.Key;
                        var name = Path.Combine(z.ToString(), tx.ToString(), ty + ".png");
                        var source = new[] { Path.Combine(backup, name), Path.Combine(images, name) }.FirstOrDefault(File.Exists);
                        if (source == null) continue;
                        all++;
                        using (var original = Load(source))
                        using (var clean = Redraw(scale, tx, ty))
                            if (original.Width == TileSize && SameOutside(original, clean, area.Value)) same++;
                    }
                    if (same * 2 < all || all == 0)
                        return $"a térképképekhez NEM nyúltam, mert az újrarajzolt térkép eltér ({same}/{all} egyezik)";
                }

                Console.WriteLine($"{z}. szint: {areas.Count} kép");
                foreach (var area in areas)
                {
                    var (tx, ty) = area.Key;
                    var name = Path.Combine(z.ToString(), tx.ToString(), ty + ".png");
                    var target = Path.Combine(images, name);
                    var saved = Path.Combine(backup, name);
                    if (!File.Exists(target)) { missing++; continue; }
                    if (!File.Exists(saved))
                    {
                        Directory.CreateDirectory(Path.GetDirectoryName(saved));
                        File.Copy(target, saved);
                    }
                    using (var original = Load(saved))
                    using (var clean = Redraw(scale, tx, ty))
                    {
                        if (original.Width != TileSize || !SameOutside(original, clean, area.Value)) different++;
                        if (original.Width != TileSize) continue;
                        foreach (var part in area.Value)
                            for (var y = part.Top; y < part.Bottom; y++)
                            for (var x = part.Left; x < part.Right; x++)
                                original.SetPixel(x, y, clean.GetPixel(x, y));
                        original.Save(target, ImageFormat.Png);
                    }
                    if (++done % 200 == 0) Console.WriteLine($"  {done} kép kész");
                }
            }
            return $"{done} térképkép megtisztítva, {missing} nem létezett, {different} környezete eltért az újrarajzolttól";
        }

        private static int Floor(int pixel) => (int) Math.Floor(pixel / (double) TileSize);

        /// <summary>32 bites másolat, hogy a fájl ne maradjon nyitva.</summary>
        private static Bitmap Load(string path)
        {
            using (var file = new Bitmap(path))
            {
                var copy = new Bitmap(file.Width, file.Height, PixelFormat.Format32bppArgb);
                for (var y = 0; y < file.Height; y++)
                for (var x = 0; x < file.Width; x++) copy.SetPixel(x, y, file.GetPixel(x, y));
                return copy;
            }
        }

        /// <summary>Mintavétel a logókon kívül: ugyanazt a térképet rajzoltuk-e újra.</summary>
        private static bool SameOutside(Bitmap a, Bitmap b, List<Rectangle> skipped)
        {
            int all = 0, wrong = 0;
            for (var y = 1; y < TileSize; y += 3)
            for (var x = 1; x < TileSize; x += 3)
            {
                if (skipped.Any(r => r.Contains(x, y))) continue;
                Color p = a.GetPixel(x, y), q = b.GetPixel(x, y);
                all++;
                if (Math.Abs(p.R - q.R) + Math.Abs(p.G - q.G) + Math.Abs(p.B - q.B) > 60) wrong++;
            }
            return wrong * 50 <= all;
        }
    }
}
