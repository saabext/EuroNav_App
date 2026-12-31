using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using Newtonsoft.Json;
using TsMap;
using TsMap.Common;
using TsMap.FileSystem;
using TsMap.Helpers;

namespace EuroNavExport
{
    /// <summary>
    /// A térképen elhelyezett modellek (épületek) helye és befoglaló mérete, valamint az utcafrontot alkotó
    /// épületsorok. A szűrés és az alaprajzok rajzolása külön lépés.
    /// </summary>
    internal static class Buildings
    {
        private sealed class Model { public string Path; public float[] Box; public int Used; }

        private static readonly Regex Skipped = new Regex(
            @"/(vegetation|sign|signs|vehicle|road|roads|grass|tree|trees|traffic_light|semaphore|particle|animal|animals|human|people|bird)[/_]",
            RegexOptions.IgnoreCase);

        public static string Write(string path)
        {
            var fs = UberFileSystem.Instance;
            var models = ReadModels();
            Console.WriteLine($"{models.Count} modell a definíciókban");

            var nodes = new Dictionary<ulong, double[]>();
            var placed = new List<SectorReader.Placed>();
            var rows = new List<SectorReader.Row>();
            var failures = new List<string>();
            var samples = new List<KeyValuePair<string, byte[]>>();
            int sectors = 0;

            foreach (var file in SectorFiles())
            {
                var data = fs.GetFile(file)?.Entry.Read();
                if (data == null || data.Length < 20) continue;
                sectors++;
                var reader = new SectorReader(data);
                reader.Read();
                foreach (var n in reader.Nodes) nodes[n.Key] = n.Value;
                placed.AddRange(reader.Models);
                rows.AddRange(reader.Rows);
                if (reader.Error != null)
                {
                    failures.Add($"{file} v{reader.Version}: {reader.Error}");
                    if (samples.Count < 4 && data.Length < 3_000_000) samples.Add(new KeyValuePair<string, byte[]>(file, data));
                }
                if (sectors % 500 == 0) Console.WriteLine($"{sectors} térképrészlet kész, {placed.Count} modell");
            }
            Console.WriteLine($"{sectors} térképrészlet, {placed.Count} elhelyezett modell, {rows.Count} épületsor, {failures.Count} olvasási hiba");

            var used = new Dictionary<ulong, Model>();
            foreach (var p in placed)
            {
                if (!models.TryGetValue(p.Token, out var m)) continue;
                m.Used++;
                used[p.Token] = m;
            }
            var definitions = RowDefinitions();
            var rowPaths = new HashSet<string>();
            foreach (var text in definitions.Values)
                foreach (Match m in Regex.Matches(text, "\"(/[^\"]+\\.pmd)\"")) rowPaths.Add(m.Groups[1].Value);

            var boxes = new Dictionary<string, float[]>();
            int done = 0;
            var paths = used.Values.Select(m => m.Path).Where(p => !Skipped.IsMatch(p)).Concat(rowPaths).Distinct().ToList();
            foreach (var p in paths)
            {
                var box = ReadBox(p);
                if (box != null) boxes[p] = box;
                if (++done % 500 == 0) Console.WriteLine($"{done} / {paths.Count} modell mérete kész");
            }
            foreach (var m in used.Values) boxes.TryGetValue(m.Path, out m.Box);

            int written = 0;
            using (var file = File.Create(path))
            using (var zip = new GZipStream(file, CompressionLevel.Optimal))
            using (var text = new StreamWriter(zip, new UTF8Encoding(false)))
            using (var w = new JsonTextWriter(text))
            {
                void Numbers(IEnumerable<double> values)
                {
                    w.WriteStartArray();
                    foreach (var v in values) w.WriteValue(double.IsNaN(v) || double.IsInfinity(v) ? 0 : Math.Round(v, 3));
                    w.WriteEndArray();
                }

                w.WriteStartObject();
                w.WritePropertyName("format");
                w.WriteValue(1);

                w.WritePropertyName("models");
                w.WriteStartObject();
                foreach (var pair in used)
                {
                    w.WritePropertyName(ScsToken.TokenToString(pair.Key));
                    w.WriteStartObject();
                    w.WritePropertyName("path");
                    w.WriteValue(pair.Value.Path);
                    w.WritePropertyName("used");
                    w.WriteValue(pair.Value.Used);
                    if (pair.Value.Box != null)
                    {
                        w.WritePropertyName("box");
                        Numbers(pair.Value.Box.Select(v => (double) v));
                    }
                    w.WriteEndObject();
                }
                w.WriteEndObject();

                // [modell, x, y, z, qw, qx, qy, qz, sx, sy, sz]
                w.WritePropertyName("placed");
                w.WriteStartArray();
                foreach (var p in placed)
                {
                    if (!used.TryGetValue(p.Token, out var m) || m.Box == null || !nodes.TryGetValue(p.Node, out var n)) continue;
                    var width = (m.Box[7] - m.Box[4]) * Math.Abs(p.Scale[0]);
                    var height = (m.Box[8] - m.Box[5]) * Math.Abs(p.Scale[1]);
                    var depth = (m.Box[9] - m.Box[6]) * Math.Abs(p.Scale[2]);
                    if (width < 3 || depth < 3 || height < 2) continue;
                    w.WriteStartArray();
                    w.WriteValue(ScsToken.TokenToString(p.Token));
                    foreach (var v in n.Concat(p.Scale.Select(v => (double) v))) w.WriteValue(Math.Round(v, 3));
                    w.WriteEndArray();
                    written++;
                }
                w.WriteEndArray();

                w.WritePropertyName("rows");
                w.WriteStartArray();
                foreach (var row in rows)
                {
                    if (!nodes.TryGetValue(row.Start, out var a) || !nodes.TryGetValue(row.End, out var b)) continue;
                    w.WriteStartObject();
                    w.WritePropertyName("scheme");
                    w.WriteValue(ScsToken.TokenToString(row.Scheme));
                    w.WritePropertyName("a");
                    Numbers(a);
                    w.WritePropertyName("b");
                    Numbers(b);
                    w.WritePropertyName("length");
                    w.WriteValue(row.Length);
                    w.WritePropertyName("seed");
                    w.WriteValue(row.Seed);
                    w.WritePropertyName("stretch");
                    w.WriteValue(row.Stretch);
                    w.WritePropertyName("flags");
                    w.WriteValue(row.Flags);
                    w.WriteEndObject();
                }
                w.WriteEndArray();

                w.WritePropertyName("rowDefinitions");
                w.WriteStartObject();
                foreach (var pair in definitions) { w.WritePropertyName(pair.Key); w.WriteValue(pair.Value); }
                w.WriteEndObject();
                w.WritePropertyName("rowBoxes");
                w.WriteStartObject();
                foreach (var p in rowPaths)
                {
                    if (!boxes.TryGetValue(p, out var box)) continue;
                    w.WritePropertyName(p);
                    Numbers(box.Select(v => (double) v));
                }
                w.WriteEndObject();

                // Ha valamit nem sikerült beolvasni, ebből utólag kiderül, miért.
                w.WritePropertyName("failures");
                w.WriteStartArray();
                foreach (var f in failures.Take(300)) w.WriteValue(f);
                w.WriteEndArray();
                w.WritePropertyName("samples");
                w.WriteStartObject();
                foreach (var s in samples) { w.WritePropertyName(s.Key); w.WriteValue(Convert.ToBase64String(s.Value)); }
                w.WriteEndObject();
                w.WriteEndObject();
            }

            return $"{written} épület jellegű modell, {rows.Count} épületsor, {failures.Count} olvasási hiba {sectors} térképrészletből";
        }

        private static readonly Regex Camera = new Regex(@"speed_?cam|spd_?cam|cam_?spe|cam_?spd|speed_?trap|radar|photo|fine", RegexOptions.IgnoreCase);

        /// <summary>
        /// Sebességmérő kamerák minden lehetséges formában: táblák, akasztók, eseményindítók, modellek
        /// és a kereszteződés-minták eseménypontjai.
        /// </summary>
        public static string WriteCameras(string path)
        {
            var nodes = new Dictionary<ulong, double[]>();
            var things = new List<SectorReader.Thing>();
            var placed = new List<SectorReader.Placed>();
            int sectors = 0, failed = 0;
            var models = ReadModels();
            var wanted = new HashSet<ulong>(models.Where(m => Camera.IsMatch(m.Value.Path)).Select(m => m.Key));
            foreach (var file in SectorFiles())
            {
                var data = UberFileSystem.Instance.GetFile(file)?.Entry.Read();
                if (data == null || data.Length < 20) continue;
                var reader = new SectorReader(data);
                reader.Read();
                if (reader.Error != null) failed++;
                things.AddRange(reader.Things);
                var cameras = reader.Models.Where(m => wanted.Contains(m.Token)).ToList();
                placed.AddRange(cameras);
                var needed = new HashSet<ulong>(reader.Things.SelectMany(t => t.Nodes).Concat(cameras.Select(m => m.Node)));
                foreach (var n in reader.Nodes) if (needed.Contains(n.Key)) nodes[n.Key] = n.Value;
                if (++sectors % 500 == 0) Console.WriteLine($"{sectors} térképrészlet kész");
            }

            var triggers = new Dictionary<string, object>();
            foreach (var pair in PrefabFiles())
            {
                try
                {
                    var def = PrefabDef.Read(PathHelper.EnsureLocalPath(pair.Value));
                    if (def.Triggers.Count > 0)
                        triggers[pair.Key.ToString("x")] = def.Triggers.Select(t => new { a = ScsToken.TokenToString(t.Action & long.MaxValue), p = t.Pos, id = t.Id, f = t.Flags });
                }
                catch (Exception) { /* a hiányzó mintákat az utaknál már jeleztük */ }
            }

            // Definíciók: a táblák modelljei és minden, ami kamerára utal.
            var definitions = WorldFiles("trigger");
            foreach (var pair in WorldFiles("hookup")) definitions[pair.Key] = pair.Value;
            foreach (var pair in WorldFiles("sign")) definitions[pair.Key] = pair.Value;
            foreach (var folder in new[] { "def", "def/world" })
            {
                foreach (var name in UberFileSystem.Instance.GetDirectory(folder)?.GetFiles() ?? new List<string>())
                {
                    if (definitions.ContainsKey(name) || !(name.EndsWith(".sii") || name.EndsWith(".sui"))) continue;
                    var data = UberFileSystem.Instance.GetFile($"{folder}/{name}")?.Entry.Read();
                    if (data == null || data.Length > 4_000_000) continue;
                    var text = Encoding.UTF8.GetString(data);
                    if (Regex.IsMatch(text, @"speed_?cam|spd_?cam|cam_?speed", RegexOptions.IgnoreCase)) definitions[name] = text;
                }
            }

            double[] At(ulong node) => nodes.TryGetValue(node, out var n) ? n.Select(v => Math.Round(v, 3)).ToArray() : null;
            using (var file = File.Create(path))
            using (var zip = new GZipStream(file, CompressionLevel.Optimal))
            using (var text = new StreamWriter(zip, new UTF8Encoding(false)))
            {
                new JsonSerializer().Serialize(text, new
                {
                    format = 1,
                    // [fajta, nevek, jelzők, sugár, [[x, y, z, qw, qx, qy, qz], ...]]
                    things = things.Select(t => new object[] { t.Kind, t.Names, t.Flags, t.Radius, t.Nodes.Select(At).Where(p => p != null) }),
                    models = placed.Select(m => new object[] { models[m.Token].Path, At(m.Node) }),
                    prefabTriggers = triggers,
                    definitions,
                });
            }
            return $"{things.Count(t => t.Kind == "sign")} tábla, {things.Count(t => t.Kind == "trigger")} eseményindító, " +
                   $"{things.Count(t => t.Kind == "hookup")} akasztó, {placed.Count} kameramodell, {failed} olvasási hiba {sectors} térképrészletből";
        }

        /// <summary>Minden kereszteződés jelzői és lámpakészlete, a készletek leírása és a forgalmi területek.</summary>
        public static string WriteSignals(string path)
        {
            var junctions = new Dictionary<ulong, SectorReader.Junction>();
            var areas = new List<SectorReader.Area>();
            var nodes = new Dictionary<ulong, double[]>();
            int sectors = 0, failed = 0;
            foreach (var file in SectorFiles())
            {
                var data = UberFileSystem.Instance.GetFile(file)?.Entry.Read();
                if (data == null || data.Length < 20) continue;
                var reader = new SectorReader(data);
                reader.Read();
                if (reader.Error != null) failed++;
                foreach (var j in reader.Junctions) junctions[j.Node] = j;
                areas.AddRange(reader.Areas);
                if (reader.Areas.Count > 0) foreach (var n in reader.Nodes) nodes[n.Key] = n.Value;
                if (++sectors % 500 == 0) Console.WriteLine($"{sectors} térképrészlet kész");
            }

            var lamps = new Dictionary<string, object>();
            var usedModels = new HashSet<ulong>(junctions.Values.Select(j => j.Model));
            foreach (var pair in PrefabFiles())
            {
                if (!usedModels.Contains(pair.Key)) continue;
                try
                {
                    var def = PrefabDef.Read(PathHelper.EnsureLocalPath(pair.Value));
                    if (def.Semaphores.Count == 0) continue;
                    lamps[pair.Key.ToString("x")] = new
                    {
                        file = pair.Value,
                        semaphores = def.Semaphores.Select(s => new { id = s.Id, type = s.Type, profile = s.Profile.ToString("x") }),
                    };
                }
                catch (Exception ex) { Console.WriteLine($"Hibás kereszteződés-minta: {pair.Value}: {ex.Message}"); }
            }

            using (var file = File.Create(path))
            using (var zip = new GZipStream(file, CompressionLevel.Optimal))
            using (var text = new StreamWriter(zip, new UTF8Encoding(false)))
            {
                new JsonSerializer().Serialize(text, new
                {
                    format = 2,
                    // csomópont: [minta, változat, jelzők, lámpakészlet]
                    junctions = junctions.ToDictionary(p => p.Key.ToString("x"), p => new[]
                    {
                        p.Value.Model.ToString("x"), p.Value.Variant.ToString("x"), p.Value.Flags.ToString("x"), p.Value.Profile.ToString("x"),
                    }),
                    lamps,
                    areas = areas.Select(a => new
                    {
                        flags = a.Flags,
                        rule = a.Rule.ToString("x"),
                        points = a.Nodes.Where(nodes.ContainsKey).Select(n => new[] { nodes[n][0], nodes[n][2] }),
                    }),
                    definitions = WorldFiles("semaphore"),
                });
            }
            var shown = junctions.Values.Count(j => (j.Flags >> 19 & 1) == 1);
            return $"{junctions.Count} kereszteződés, ebből {shown} jelzővel, {lamps.Count} lámpás minta, {areas.Count} forgalmi terület, " +
                   $"{failed} olvasási hiba {sectors} térképrészletből";
        }

        private static Dictionary<ulong, string> PrefabFiles()
        {
            var result = new Dictionary<ulong, string>();
            foreach (var text in WorldFiles("prefab").Values)
            {
                ulong token = 0;
                foreach (var line in text.Split('\n'))
                {
                    var (valid, key, value) = SiiHelper.ParseLine(line);
                    if (valid && key == "prefab_model")
                    {
                        var parts = value.Split('.');
                        token = parts.Length < 2 ? 0 : ScsToken.StringToToken(SiiHelper.Trim(parts[1].Trim('{', ' ')));
                    }
                    else if (valid && key == "prefab_desc" && token != 0 && value.Contains('"'))
                    {
                        result[token] = value.Split('"')[1];
                        token = 0;
                    }
                }
            }
            return result;
        }

        private static IEnumerable<string> SectorFiles()
        {
            var map = UberFileSystem.Instance.GetDirectory("map/europe");
            return map == null
                ? Enumerable.Empty<string>()
                : map.GetFilesByExtension("map/europe", ".aux", ".base").Distinct();
        }

        private static Dictionary<ulong, Model> ReadModels()
        {
            var result = new Dictionary<ulong, Model>();
            foreach (var text in WorldFiles("model").Values)
            {
                ulong token = 0;
                foreach (var line in text.Split('\n'))
                {
                    var (valid, key, value) = SiiHelper.ParseLine(line);
                    if (valid && key == "model_def")
                    {
                        var parts = value.Split('.');
                        token = parts.Length < 2 ? 0 : ScsToken.StringToToken(SiiHelper.Trim(parts[1].Trim('{', ' ')));
                    }
                    else if (valid && key == "model_desc" && token != 0 && value.Contains('"'))
                    {
                        result[token] = new Model { Path = value.Split('"')[1] };
                        token = 0;
                    }
                }
            }
            return result;
        }

        private static Dictionary<string, string> RowDefinitions() => WorldFiles("building");

        private static Dictionary<string, string> WorldFiles(string prefix)
        {
            var result = new Dictionary<string, string>();
            var directory = UberFileSystem.Instance.GetDirectory("def/world");
            if (directory == null) return result;
            foreach (var name in directory.GetFiles(prefix).Where(n => n.StartsWith(prefix)))
            {
                var data = UberFileSystem.Instance.GetFile($"def/world/{name}")?.Entry.Read();
                if (data != null) result[name] = Encoding.UTF8.GetString(data);
            }
            return result;
        }

        /// <summary>A modell befoglaló doboza: közép (3), átló, legkisebb (3), legnagyobb (3) koordináta.</summary>
        private static float[] ReadBox(string path)
        {
            try
            {
                var file = UberFileSystem.Instance.GetFile(PathHelper.EnsureLocalPath(Path.ChangeExtension(path, ".pmg").Replace('\\', '/')));
                var data = file?.Entry.Read();
                if (data == null || data.Length < 72 || data[1] != 'g' || data[2] != 'm' || data[3] != 'P') return null;
                return Enumerable.Range(0, 10).Select(i => BitConverter.ToSingle(data, 32 + 4 * i)).ToArray();
            }
            catch (Exception)
            {
                return null;
            }
        }
    }

    /// <summary>
    /// Egy térképrészlet (.base/.aux) elemeinek sorfolytonos végigolvasása. Az elemek mérete nincs a fájlban,
    /// ezért a többi típust is mezőről mezőre át kell lépni.
    /// </summary>
    internal sealed class SectorReader
    {
        public sealed class Placed { public ulong Token, Node; public float[] Scale; }

        public sealed class Junction { public ulong Node, Model, Variant, Profile; public uint Flags; }

        public sealed class Area { public uint Flags; public ulong Rule; public ulong[] Nodes; }

        /// <summary>Tábla, akasztó (hookup) vagy eseményindító: azonosítók és csomópontok.</summary>
        public sealed class Thing { public string Kind; public string[] Names; public ulong[] Nodes; public uint Flags; public float Radius; }

        public readonly List<Thing> Things = new List<Thing>();

        public sealed class Row { public ulong Scheme, Start, End; public float Length, Stretch; public uint Seed, Flags; }

        public readonly List<Placed> Models = new List<Placed>();
        public readonly List<Row> Rows = new List<Row>();
        public readonly List<KeyValuePair<ulong, double[]>> Nodes = new List<KeyValuePair<ulong, double[]>>();
        /// <summary>Kereszteződések; a jelzők 19. bitje mondja meg, hogy a lámpák, sorompók megjelennek-e.</summary>
        public readonly List<Junction> Junctions = new List<Junction>();
        /// <summary>Forgalmi területek (jelzők, szabály, csomópontok); az 1. bit eltávolítja a lámpákat.</summary>
        public readonly List<Area> Areas = new List<Area>();
        public string Error;
        public int Version;

        private readonly byte[] _d;
        private int _o;

        public SectorReader(byte[] data) { _d = data; }

        public void Read()
        {
            uint type = 0;
            int index = 0, start = 0;
            try
            {
                Version = (int) U32();
                Skip(12); // játékazonosító, kitöltés
                var count = Count(4);
                for (index = 0; index < count; index++)
                {
                    start = _o;
                    type = U32();
                    Item(type);
                }
                type = 0;
                ReadNodes();
            }
            catch (Exception ex)
            {
                Error = $"{index}. elem, típus {type}, hely {start}: {ex.Message}";
            }
        }

        private void Skip(int n)
        {
            if (n < 0 || _o + n > _d.Length) throw new InvalidDataException("túlfutás");
            _o += n;
        }

        private uint U32() { Skip(4); return BitConverter.ToUInt32(_d, _o - 4); }
        private int U16() { Skip(2); return BitConverter.ToUInt16(_d, _o - 2); }
        private int U8() { Skip(1); return _d[_o - 1]; }
        private ulong U64() { Skip(8); return BitConverter.ToUInt64(_d, _o - 8); }
        private float F() { Skip(4); return BitConverter.ToSingle(_d, _o - 4); }

        /// <summary>Elemszám; a hibás (elcsúszott) olvasás itt derül ki a leghamarabb.</summary>
        private int Count(int itemSize)
        {
            var n = U32();
            if ((long) n * itemSize > _d.Length - _o) throw new InvalidDataException($"hihetetlen elemszám: {n}");
            return (int) n;
        }

        private int Array32(int size) { var n = Count(size); Skip(n * size); return n; }

        private void ReadNodes()
        {
            var n = Count(56);
            for (var i = 0; i < n; i++)
            {
                var o = _o;
                Skip(56);
                var v = new double[7];
                for (var k = 0; k < 3; k++) v[k] = BitConverter.ToInt32(_d, o + 8 + 4 * k) / 256.0;
                for (var k = 0; k < 4; k++) v[3 + k] = BitConverter.ToSingle(_d, o + 20 + 4 * k);
                Nodes.Add(new KeyValuePair<ulong, double[]>(BitConverter.ToUInt64(_d, o), v));
            }
        }

        private void Quad()
        {
            Skip(U16() * 10);
            Skip(U16() * 4);
            Skip(4);
            Array32(4);
            Array32(16);
            Array32(16);
        }

        private void Item(uint type)
        {
            Skip(8 + 12 + 12 + 12 + 4); // azonosító, hely, befoglaló adatok
            var flags = U32();
            Skip(1); // látótávolság
            int n;
            switch (type)
            {
                case 1: // terep
                    Skip(16 + 24 + 12 + 3 * 10);
                    Skip(2 * (2 + 12 + 12 + 3 * 16 + 4));
                    Array32(20);
                    Quad();
                    Quad();
                    Skip(32);
                    break;
                case 2: // épületsor
                {
                    var row = new Row { Scheme = U64(), Flags = flags };
                    Skip(8);
                    row.Start = U64();
                    row.End = U64();
                    row.Length = F();
                    row.Seed = U32();
                    row.Stretch = F();
                    Array32(4);
                    Rows.Add(row);
                    break;
                }
                case 3: // út: a jelzők első 4 bájtja után
                    Skip(4 + 8 * 9 + 12 * 2 + 8 * 3 + 3 * 20 + 8 + 16 + 4);
                    break;
                case 4: // kereszteződés
                {
                    var junction = new Junction { Model = U64(), Variant = U64(), Flags = flags };
                    Array32(8);
                    n = Count(8);
                    var first = n > 0 ? BitConverter.ToUInt64(_d, _o) : 0;
                    Skip(n * 8);
                    Array32(8);
                    Skip(8 + 2 + n * 12);
                    junction.Node = first;
                    junction.Profile = U64();
                    Junctions.Add(junction);
                    break;
                }
                case 5: // modell
                {
                    var model = new Placed { Token = U64() };
                    Skip(16);
                    Array32(8);
                    model.Node = U64();
                    model.Scale = new[] { F(), F(), F() };
                    Skip(16);
                    Models.Add(model);
                    break;
                }
                case 6: Skip(32); Array32(12); break;
                case 7: Skip(16); Array32(8); break;
                case 8: Array32(8); break;
                case 9: Array32(8); Skip(24 + 12 + 4); Array32(4); Array32(8); break;
                case 11: Skip(12 + (Version >= 901 ? 16 : 0) + 8); break;
                case 12: Skip(24); break;
                case 13: Skip(32); break;
                case 18: Skip(16); break;
                case 19: Skip(36); break;
                case 22: Skip(28); Array32(8); break;
                case 23: Array32(8); Skip(8); break;
                case 34: // eseményindító
                {
                    Array32(8);
                    n = Count(8);
                    var trigger = new Thing { Kind = "trigger", Nodes = new ulong[n], Flags = flags };
                    for (var i = 0; i < n; i++) trigger.Nodes[i] = U64();
                    var names = new List<string>();
                    for (var actions = Count(12); actions > 0; actions--)
                    {
                        names.Add(ScsToken.TokenToString(U64() & long.MaxValue));
                        var own = (int) U32();
                        if (own < 0) continue;
                        Skip(own * 4);
                        for (var k = Count(8); k > 0; k--) names.Add("=" + ReadText());
                        Array32(8);
                        Skip(8);
                    }
                    if (n == 1) trigger.Radius = F();
                    trigger.Names = names.ToArray();
                    Things.Add(trigger);
                    break;
                }
                case 35: Skip(16); Array32(8); break;
                case 36: Sign(flags); break;
                case 37: Skip(24); break;
                case 38: // forgalmi terület
                {
                    Array32(8);
                    n = Count(8);
                    var area = new Area { Flags = flags, Nodes = new ulong[n] };
                    for (var i = 0; i < n; i++) area.Nodes[i] = U64();
                    area.Rule = U64();
                    Skip(4);
                    Areas.Add(area);
                    break;
                }
                case 39: Skip(16 * 12 + 4 + 8 + 4 + 3 * 11); Array32(20); Quad(); break;
                case 40: // összetett elem: saját elemekkel és csomópontokkal
                    Skip(8);
                    for (n = Count(57); n > 0; n--) Item(U32());
                    ReadNodes();
                    break;
                case 41: Array32(8); Skip(8); Array32(28); Array32(16); Array32(8); break;
                case 42: Array32(8); Skip(4); break;
                case 43: Skip(8); Array32(20); Array32(8); Array32(8); break;
                case 44: // görbe menti elemek (kerítés, korlát)
                    Skip(32 + 4);
                    var mask = U32();
                    for (; mask != 0; mask &= mask - 1)
                    {
                        Skip(8 + 5 * 4 + 8 + 8 + 4 * 8);
                        Array32(4);
                        Skip(20);
                    }
                    break;
                case 45: Array32(8); Array32(8); Array32(8); Array32(8); Array32(40); Skip(4); break;
                case 46:
                    Array32(8);
                    Skip(8);
                    for (n = Count(20); n > 0; n--)
                    {
                        Array32(4);
                        Strings();
                        Array32(8);
                        Skip(8);
                    }
                    break;
                case 47: Things.Add(new Thing { Kind = "hookup", Names = new[] { ReadText() }, Nodes = new[] { U64() }, Flags = flags }); break;
                case 48: Skip(16); Array32(8); break;
                case 49: Skip(8); Array32(8); for (n = 0; n < 2; n++) { Text(); Skip(4); } break;
                default: throw new InvalidDataException("ismeretlen elemtípus");
            }
        }

        private int Text()
        {
            var length = U64();
            if (length > (ulong) (_d.Length - _o)) throw new InvalidDataException("hibás szöveghossz");
            Skip((int) length);
            return (int) length;
        }

        private void Strings() { for (var n = Count(8); n > 0; n--) Text(); }

        private string ReadText()
        {
            var length = Text();
            return Encoding.UTF8.GetString(_d, _o - length, length);
        }

        private void Sign(uint itemFlags)
        {
            var token = U64();
            Things.Add(new Thing
            {
                Kind = "sign",
                Names = new[] { ScsToken.TokenToString(token & long.MaxValue) },
                Nodes = new[] { U64() },
                Flags = itemFlags,
            });
            Skip(16);
            Skip(U8() * 24);
            if (Text() == 0) return;
            for (var n = Count(9); n > 0; n--)
            {
                Skip(8);
                var flags = U8();
                if ((flags & 1) != 0) Skip(2);
                if ((flags & 2) != 0) Skip(8);
            }
            for (var n = Count(16); n > 0; n--)
            {
                Skip(12);
                for (var a = Count(7); a > 0; a--)
                {
                    var kind = U16();
                    Skip(4);
                    switch (kind)
                    {
                        case 1: Skip(1); break;
                        case 2: case 3: case 4: Skip(4); break;
                        case 5: Text(); break;
                        case 6: Skip(8); break;
                        default: throw new InvalidDataException($"ismeretlen táblajellemző: {kind}");
                    }
                }
            }
        }
    }
}
