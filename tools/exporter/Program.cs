using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;
using Newtonsoft.Json;
using TsMap;
using TsMap.FileSystem;
using TsMap.TsItem;

namespace EuroNavExport
{
    /// <summary>
    /// Nyers útadatokat ír ki a játékfájlokból: utak (végpontok + forgásszög + sávok),
    /// kereszteződések (prefab) sávívei és lámpái, kompjáratok. A gráfot ebből külön lépés építi.
    /// </summary>
    internal static class Program
    {
        private const string OutputName = "RoadData.json.gz";

        [STAThread]
        private static int Main(string[] args)
        {
            try
            {
                Console.OutputEncoding = Encoding.UTF8;
                // Alapból a közeli nézet alakzatait írja ki; a cégcserélő mod ikonjaihoz: --logok, az úthálózathoz: --utak, épületek: --epuletek,
                // lámpák: --lampak, sebességmérő kamerák: --kamerak, a teljes térkép képekkel: --terkep=mappa
                var gameDir = args.FirstOrDefault(a => !a.StartsWith("--")) ?? PickGameDir();
                if (gameDir == null) return Finish("Nem lett mappa kiválasztva.", 1);
                if (!File.Exists(Path.Combine(gameDir, "base_map.scs")) && !File.Exists(Path.Combine(gameDir, "base.scs")))
                    return Finish("Ebben a mappában nincsenek játékfájlok (base.scs): " + gameDir, 1);

                Console.WriteLine("Játék mappa: " + gameDir);
                Console.WriteLine("Beolvasás... ez néhány percig is eltarthat.");
                var folder = AppDomain.CurrentDomain.BaseDirectory;
                Environment.CurrentDirectory = folder; // a ts-map innen olvassa a custom_resources.zip-et
                TileImages.CheckLibrary();
                var all = args.FirstOrDefault(a => a.StartsWith("--terkep="))?.Substring(9);
                if (all != null) return Map(gameDir, all, int.Parse(args.FirstOrDefault(a => a.StartsWith("--szint="))?.Substring(8) ?? "8"));
                if (args.Contains("--logok")) return Icons(gameDir, folder, args);
                if (!args.Any(a => a.StartsWith("--") && !a.Contains("=")))
                {
                    var tiles = args.FirstOrDefault(a => a.StartsWith("--csempek="))?.Substring(10) ?? FindTiles(folder);
                    if (tiles == null) return Finish("Nem található a Tiles mappa (TileMapInfo.json). Tedd ezt a mappát a Tiles mellé.", 1);
                    var map = new TsMapper(gameDir, new List<Mod>());
                    map.Parse();
                    if (map.Roads.Count == 0) return Finish("Nem sikerült a térképet beolvasni.", 1);
                    var shapes = MapShapes.Write(map, Path.Combine(tiles, "map.bin"));
                    Thread.Sleep(500);
                    return Finish($"KÉSZ: {shapes}", 0);
                }
                if (args.Contains("--utak"))
                {
                    KeepHidden = true;
                    var mapper = new TsMapper(gameDir, new List<Mod>());
                    mapper.Parse();
                    if (mapper.Roads.Count == 0) return Finish("Nem sikerült utakat beolvasni.", 1);
                    var output = Path.Combine(folder, OutputName);
                    var summary = Write(mapper, output);
                    Thread.Sleep(500); // a ts-map naplója külön szálon ír
                    return Finish($"KÉSZ: {summary}\nFájl: {output}", 0);
                }
                UberFileSystem.Instance.AddSourceDirectory(gameDir);
                string name, result;
                if (args.Contains("--epuletek")) result = Buildings.Write(Path.Combine(folder, name = "Buildings.json.gz"));
                else if (args.Contains("--lampak")) result = Buildings.WriteSignals(Path.Combine(folder, name = "Signals.json.gz"));
                else result = Buildings.WriteCameras(Path.Combine(folder, name = "Cameras.json.gz"));
                var target = Path.Combine(folder, name);
                return Finish($"KÉSZ: {result}\nFájl: {target}", 0);
            }
            catch (Exception ex)
            {
                return Finish("Hiba: " + ex, 1);
            }
        }

        /// <summary>A térképen rejtett utak és elemek is kellenek-e (útvonaltervezéshez igen, rajzoláshoz nem).</summary>
        public static bool KeepHidden;

        /// <summary>--terkep=mappa [--szint=8]: a teljes térkép egy üres mappába: képek, városok, ikonok, map.bin, logos.bin.</summary>
        private static int Map(string gameDir, string tiles, int lastLevel)
        {
            var mods = new List<Mod>();
            var modRoot = Logos.FindMod(gameDir);
            if (modRoot != null)
            {
                Console.WriteLine("Cégcserélő mod: " + modRoot);
                mods.Add(new Mod(Logos.PackIcons(modRoot)) { Load = true });
            }
            var map = new TsMapper(gameDir, mods);
            map.Parse();
            if (map.Roads.Count == 0 || map.Cities.Count == 0) return Finish("Nem sikerült a térképet beolvasni.", 1);
            Console.WriteLine($"Beolvasva: {map.Cities.Count} város, {map.Roads.Count} útszakasz. Jön a rajzolás.");
            var images = TileImages.Write(map, tiles, lastLevel);
            var shapes = MapShapes.Write(map, Path.Combine(tiles, "map.bin"));
            var icons = Logos.WriteIcons(map, Path.Combine(tiles, "logos.bin"));
            Thread.Sleep(500);
            return Finish($"KÉSZ: {images}; {shapes}; {icons}", 0);
        }

        private static int Icons(string gameDir, string folder, string[] args)
        {
            string Option(string name) => args.FirstOrDefault(a => a.StartsWith(name + "="))?.Substring(name.Length + 1);
            var modRoot = Option("--mod") ?? Logos.FindMod(gameDir);
            if (modRoot == null) return Finish("Nem található cégcserélő mod a Steam Műhely mappájában.", 1);
            var tiles = Option("--csempek") ?? FindTiles(folder);
            if (tiles == null) return Finish("Nem található a Tiles mappa (TileMapInfo.json). Tedd ezt a mappát a Tiles mellé.", 1);
            Console.WriteLine("Mod: " + modRoot);
            Console.WriteLine("Térképképek: " + tiles);
            var icons = Logos.PackIcons(modRoot);
            var mapper = new TsMapper(gameDir, new List<Mod> { new Mod(icons) { Load = true } });
            mapper.Parse();
            if (mapper.Roads.Count == 0) return Finish("Nem sikerült a térképet beolvasni.", 1);
            var written = Logos.WriteIcons(mapper, Path.Combine(tiles, "logos.bin"));
            Console.WriteLine(written + " kiolvasva. Jön a régi logók eltüntetése a képekről...");
            var cleaned = Logos.CleanTiles(mapper, tiles, Path.Combine(folder, "Eredeti_kepek"), args.Contains("--mindenkepp"));
            Thread.Sleep(500);
            return Finish($"KÉSZ: {written}, {cleaned}", 0);
        }

        private static string FindTiles(string folder)
        {
            for (var at = new DirectoryInfo(folder); at != null; at = at.Parent)
                foreach (var candidate in new[] { at.FullName, Path.Combine(at.FullName, "Tiles") })
                    if (File.Exists(Path.Combine(candidate, "TileMapInfo.json"))) return candidate;
            return null;
        }

        private static int Finish(string message, int code)
        {
            Console.WriteLine();
            Console.WriteLine(message);
            if (!Console.IsInputRedirected)
            {
                Console.WriteLine("Nyomj Entert a bezáráshoz.");
                Console.ReadLine();
            }
            return code;
        }

        private static string PickGameDir()
        {
            var found = FindSteamGame();
            if (found != null) return found;
            using (var dialog = new FolderBrowserDialog { Description = "Válaszd ki az Euro Truck Simulator 2 telepítési mappáját" })
            {
                return dialog.ShowDialog() == DialogResult.OK ? dialog.SelectedPath : null;
            }
        }

        private static string FindSteamGame()
        {
            var steam = Registry.CurrentUser.OpenSubKey(@"Software\Valve\Steam")?.GetValue("SteamPath") as string;
            if (steam == null) return null;
            var libraries = new List<string> { steam };
            var vdf = Path.Combine(steam, "steamapps", "libraryfolders.vdf");
            if (File.Exists(vdf))
            {
                foreach (Match m in Regex.Matches(File.ReadAllText(vdf), "\"path\"\\s+\"([^\"]+)\""))
                    libraries.Add(m.Groups[1].Value.Replace(@"\\", @"\"));
            }
            return libraries
                .Select(l => Path.GetFullPath(Path.Combine(l, "steamapps", "common", "Euro Truck Simulator 2")))
                .FirstOrDefault(p => File.Exists(Path.Combine(p, "base.scs")));
        }

        private static double R(double v) => Math.Round(v, 3);

        private static string Write(TsMapper mapper, string path)
        {
            var usedNodes = new HashSet<ulong>();
            var looks = new Dictionary<string, TsRoadLook>();
            var prefabs = new Dictionary<string, TsPrefab>();
            int roadCount = 0, prefabCount = 0, ferryCount = 0, failedPrefabs = 0, curveCount = 0;

            using (var file = File.Create(path))
            using (var zip = new GZipStream(file, CompressionLevel.Optimal))
            using (var text = new StreamWriter(zip, new UTF8Encoding(false)))
            using (var w = new JsonTextWriter(text))
            {
                void Prop(string name, object value) { w.WritePropertyName(name); w.WriteValue(value); }
                void Floats(string name, params double[] values)
                {
                    w.WritePropertyName(name);
                    w.WriteStartArray();
                    foreach (var v in values) w.WriteValue(R(v));
                    w.WriteEndArray();
                }
                void Ints(string name, IEnumerable<int> values)
                {
                    w.WritePropertyName(name);
                    w.WriteStartArray();
                    foreach (var v in values) w.WriteValue(v);
                    w.WriteEndArray();
                }

                w.WriteStartObject();
                Prop("format", 1);

                w.WritePropertyName("roads");
                w.WriteStartArray();
                foreach (var road in mapper.Roads)
                {
                    var start = road.GetStartNode();
                    var end = road.GetEndNode();
                    if (start == null || end == null || road.RoadLook == null) continue;
                    usedNodes.Add(start.Uid);
                    usedNodes.Add(end.Uid);
                    var look = road.RoadLook.Token.ToString("x");
                    looks[look] = road.RoadLook;
                    w.WriteStartObject();
                    Prop("s", start.Uid.ToString("x"));
                    Prop("e", end.Uid.ToString("x"));
                    Prop("l", look);
                    if (road.Hidden) Prop("hidden", true);
                    if (road.IsSecret) Prop("secret", true);
                    if (road.DlcGuard != 0) Prop("dlc", road.DlcGuard);
                    w.WriteEndObject();
                    roadCount++;
                }
                w.WriteEndArray();

                w.WritePropertyName("prefabs");
                w.WriteStartArray();
                foreach (var item in mapper.Prefabs)
                {
                    if (item.Prefab == null || item.Nodes == null || item.Nodes.Count == 0) continue;
                    var token = item.Prefab.Token.ToString("x");
                    prefabs[token] = item.Prefab;
                    foreach (var uid in item.Nodes) usedNodes.Add(uid);
                    w.WriteStartObject();
                    Prop("p", token);
                    Prop("o", item.Origin);
                    w.WritePropertyName("n");
                    w.WriteStartArray();
                    foreach (var uid in item.Nodes) w.WriteValue(uid.ToString("x"));
                    w.WriteEndArray();
                    if (item.Hidden) Prop("hidden", true);
                    if (item.IsSecret) Prop("secret", true);
                    if (item.DlcGuard != 0) Prop("dlc", item.DlcGuard);
                    w.WriteEndObject();
                    prefabCount++;
                }
                w.WriteEndArray();

                w.WritePropertyName("nodes");
                w.WriteStartObject();
                foreach (var uid in usedNodes)
                {
                    var node = mapper.GetNodeByUid(uid);
                    if (node != null) Floats(uid.ToString("x"), node.X, node.Z, node.Rotation);
                }
                w.WriteEndObject();

                w.WritePropertyName("roadLooks");
                w.WriteStartObject();
                foreach (var pair in looks)
                {
                    w.WritePropertyName(pair.Key);
                    w.WriteStartObject();
                    Prop("offset", pair.Value.Offset);
                    w.WritePropertyName("left");
                    w.WriteStartArray();
                    foreach (var lane in pair.Value.LanesLeft) w.WriteValue(lane.Trim().Trim('"'));
                    w.WriteEndArray();
                    w.WritePropertyName("right");
                    w.WriteStartArray();
                    foreach (var lane in pair.Value.LanesRight) w.WriteValue(lane.Trim().Trim('"'));
                    w.WriteEndArray();
                    w.WriteEndObject();
                }
                w.WriteEndObject();

                w.WritePropertyName("prefabDefs");
                w.WriteStartObject();
                foreach (var pair in prefabs)
                {
                    PrefabDef def;
                    try { def = PrefabDef.Read(pair.Value.FilePath); }
                    catch (Exception ex)
                    {
                        Console.WriteLine($"Hibás prefab: {pair.Value.FilePath}: {ex.Message}");
                        failedPrefabs++;
                        continue;
                    }
                    w.WritePropertyName(pair.Key);
                    w.WriteStartObject();
                    Prop("file", pair.Value.FilePath);
                    Prop("version", def.Version);
                    w.WritePropertyName("nodes");
                    w.WriteStartArray();
                    foreach (var n in def.Nodes)
                    {
                        w.WriteStartObject();
                        Floats("pos", n.Pos);
                        Floats("dir", n.Dir);
                        Ints("in", n.In);
                        Ints("out", n.Out);
                        w.WriteEndObject();
                    }
                    w.WriteEndArray();
                    w.WritePropertyName("curves");
                    w.WriteStartArray();
                    foreach (var c in def.Curves)
                    {
                        w.WriteStartObject();
                        Prop("flags", c.Flags);
                        Prop("leads", c.LeadsTo);
                        Floats("a", c.Start);
                        Floats("b", c.End);
                        Floats("qa", c.StartRot);
                        Floats("qb", c.EndRot);
                        Prop("len", R(c.Length));
                        Ints("next", c.Next);
                        Ints("prev", c.Prev);
                        if (c.Semaphore >= 0) Prop("sem", c.Semaphore);
                        if (c.Rule != 0) Prop("rule", c.Rule.ToString("x"));
                        w.WriteEndObject();
                        curveCount++;
                    }
                    w.WriteEndArray();
                    w.WritePropertyName("semaphores");
                    w.WriteStartArray();
                    foreach (var s in def.Semaphores)
                    {
                        w.WriteStartObject();
                        Floats("pos", s.Pos);
                        Prop("type", s.Type);
                        Prop("id", s.Id);
                        w.WriteEndObject();
                    }
                    w.WriteEndArray();
                    w.WriteEndObject();
                }
                w.WriteEndObject();

                w.WritePropertyName("ferries");
                w.WriteStartArray();
                foreach (var port in mapper.FerryConnections)
                {
                    foreach (var c in mapper.LookupFerryConnection(port.FerryPortId))
                    {
                        w.WriteStartObject();
                        Floats("a", c.StartPortLocation.X, c.StartPortLocation.Y);
                        Floats("b", c.EndPortLocation.X, c.EndPortLocation.Y);
                        w.WriteEndObject();
                        ferryCount++;
                    }
                }
                w.WriteEndArray();
                w.WriteEndObject();
            }

            return $"{roadCount} útszakasz, {prefabCount} kereszteződés/elem, {curveCount} sávív-minta, {ferryCount} komp, {failedPrefabs} hibás prefab";
        }
    }

    /// <summary>
    /// A .ppd fájl számunkra fontos részei. Elrendezés a ConverterPIX (mwl4) leírása alapján, 0x15–0x19 verziók.
    /// </summary>
    internal sealed class PrefabDef
    {
        public sealed class Node { public double[] Pos; public double[] Dir; public int[] In; public int[] Out; }

        public sealed class Curve
        {
            public uint Flags, LeadsTo;
            public double[] Start, End, StartRot, EndRot;
            public float Length;
            public int[] Next, Prev;
            public int Semaphore;
            public ulong Rule;
        }

        public sealed class Semaphore { public double[] Pos; public uint Type, Id; public ulong Profile; }

        public int Version;
        public readonly List<Node> Nodes = new List<Node>();
        public readonly List<Curve> Curves = new List<Curve>();
        public readonly List<Semaphore> Semaphores = new List<Semaphore>();

        public sealed class Trigger { public uint Id, Flags; public ulong Action; public double[] Pos; }
        public readonly List<Trigger> Triggers = new List<Trigger>();

        public static PrefabDef Read(string path)
        {
            var file = UberFileSystem.Instance.GetFile(path) ?? throw new FileNotFoundException(path);
            return Parse(file.Entry.Read());
        }

        public static PrefabDef Parse(byte[] data)
        {
            var def = new PrefabDef { Version = BitConverter.ToInt32(data, 0) };
            if (def.Version < 0x15 || def.Version > 0x19)
                throw new InvalidDataException($"ismeretlen ppd verzió: 0x{def.Version:X}");

            var old = def.Version == 0x15; // a 0x16-tól eggyel több számláló van a fejlécben
            int nodeCount = I(data, 4), curveCount = I(data, 8), semaphoreCount = I(data, 16);
            int nodeOffset = I(data, old ? 44 : 48);
            int curveOffset = I(data, old ? 48 : 52);
            int semaphoreOffset = I(data, old ? 56 : 60);
            var curveSize = old ? 128 : 132;
            var semaphoreSize = def.Version >= 0x19 ? 84 : 68;

            for (var i = 0; i < nodeCount; i++)
            {
                var o = nodeOffset + i * 104;
                def.Nodes.Add(new Node
                {
                    Pos = F(data, o + 16, 3),
                    Dir = F(data, o + 28, 3),
                    In = Ia(data, o + 40, 8),
                    Out = Ia(data, o + 72, 8),
                });
            }

            for (var i = 0; i < curveCount; i++)
            {
                var o = curveOffset + i * curveSize;
                var nextCount = Math.Min(4, I(data, o + 108));
                var prevCount = Math.Min(4, I(data, o + 112));
                def.Curves.Add(new Curve
                {
                    Flags = BitConverter.ToUInt32(data, o + 8),
                    LeadsTo = BitConverter.ToUInt32(data, o + 12),
                    Start = F(data, o + 16, 3),
                    End = F(data, o + 28, 3),
                    StartRot = F(data, o + 40, 4),
                    EndRot = F(data, o + 56, 4),
                    Length = BitConverter.ToSingle(data, o + 72),
                    Next = Ia(data, o + 76, nextCount),
                    Prev = Ia(data, o + 92, prevCount),
                    Semaphore = I(data, o + 116),
                    Rule = BitConverter.ToUInt64(data, o + 120),
                });
            }

            for (var i = 0; i < semaphoreCount; i++)
            {
                var o = semaphoreOffset + i * semaphoreSize;
                def.Semaphores.Add(new Semaphore
                {
                    Pos = F(data, o, 3),
                    Type = BitConverter.ToUInt32(data, o + 28),
                    Id = BitConverter.ToUInt32(data, o + 32),
                    Profile = BitConverter.ToUInt64(data, o + 56),
                });
            }

            int triggerCount = I(data, 36), triggerOffset = I(data, old ? 80 : 84);
            for (var i = 0; i < triggerCount; i++)
            {
                var o = triggerOffset + i * 48;
                def.Triggers.Add(new Trigger
                {
                    Id = BitConverter.ToUInt32(data, o),
                    Action = BitConverter.ToUInt64(data, o + 4),
                    Flags = BitConverter.ToUInt32(data, o + 24),
                    Pos = F(data, o + 28, 3),
                });
            }

            return def;
        }

        private static int I(byte[] d, int o) => BitConverter.ToInt32(d, o);
        private static int[] Ia(byte[] d, int o, int n) => Enumerable.Range(0, Math.Max(0, n)).Select(i => I(d, o + 4 * i)).ToArray();
        private static double[] F(byte[] d, int o, int n) => Enumerable.Range(0, n).Select(i => (double) BitConverter.ToSingle(d, o + 4 * i)).ToArray();
    }
}
