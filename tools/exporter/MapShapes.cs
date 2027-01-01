using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using TsMap;
using TsMap.Common;
using TsMap.Helpers;
using TsMap.Map.Overlays;

namespace EuroNavExport
{
    /// <summary>
    /// map.bin: a térkép alakzatai az éles közeli nézethez (ugyanazok, amelyekből a ts-map a képeket rajzolja).
    /// Gzip, big-endian: 'ENMP', verzió;
    /// területek: darab; réteg (uint8), pontszám (uint16), első pont x, z (int32, 0,1 m), eltolások (int16 párok);
    /// csomóponti útdarabok: darab; felső réteg-e (uint8), x, z (int32), dx, dz (int16), szélesség az elején és a végén (uint16);
    /// utak: darab; szélesség (uint16), pontok mint fent; táblák: képek (név, hossz, PNG), majd darab; kép (uint16), x, z (int32).
    /// </summary>
    internal static class MapShapes
    {
        // Rétegek rajzolási sorrendben; a szín a maradék: 0 út, 1 világos, 2 sötét, 3 zöld.
        private const int Areas = 0, AreasOver = 4, Prefabs = 8, PrefabsOver = 12;

        /// <summary>Ezeket az alkalmazás maga rajzolja.</summary>
        private static readonly HashSet<string> OwnIcons = new HashSet<string>
            { "Parking", "Fuel", "Service", "Garage", "Recruitment", "TruckDealer", "Company" };

        private sealed class Output
        {
            private readonly MemoryStream _data = new MemoryStream();
            public int Count;

            public void U8(int v) => _data.WriteByte((byte) v);
            public void I16(int v) { U8(v >> 8); U8(v); }
            public void I32(int v) { I16(v >> 16); I16(v); }

            public void Points(IList<PointF> points)
            {
                var steps = new List<(int X, int Z)>();
                foreach (var p in points)
                {
                    int x = (int) Math.Round(p.X * 10), z = (int) Math.Round(p.Y * 10);
                    if (steps.Count > 0)
                    {
                        // Három kilométernél hosszabb oldal nem fér el egy lépésben.
                        var (fromX, fromZ) = steps[steps.Count - 1];
                        var parts = Math.Max(Math.Abs(x - fromX), Math.Abs(z - fromZ)) / 32000 + 1;
                        for (var i = 1; i < parts; i++)
                            steps.Add((fromX + (int) ((long) (x - fromX) * i / parts), fromZ + (int) ((long) (z - fromZ) * i / parts)));
                    }
                    steps.Add((x, z));
                }
                I16(steps.Count);
                I32(steps[0].X);
                I32(steps[0].Z);
                for (var i = 1; i < steps.Count; i++)
                {
                    I16(steps[i].X - steps[i - 1].X);
                    I16(steps[i].Z - steps[i - 1].Z);
                }
            }

            public void WriteTo(Stream target)
            {
                target.Write(new[] { (byte) (Count >> 24), (byte) (Count >> 16), (byte) (Count >> 8), (byte) Count }, 0, 4);
                _data.WriteTo(target);
            }
        }

        public static string Write(TsMapper mapper, string path)
        {
            var polygons = new Output();
            var pieces = new Output();
            var roads = new Output();
            var images = new Output();
            var icons = new Output();

            foreach (var area in mapper.MapAreas)
            {
                var points = area.NodeUids.Select(mapper.GetNodeByUid).Where(n => n != null).Select(n => new PointF(n.X, n.Z)).ToList();
                if (points.Count < 3) continue;
                polygons.U8((area.DrawOver ? AreasOver : Areas) + (int) (area.ColorIndex & 3));
                polygons.Points(points);
                polygons.Count++;
            }

            foreach (var item in mapper.Prefabs)
            {
                var prefab = item.Prefab;
                var origin = mapper.GetNodeByUid(item.Nodes[0]);
                if (prefab?.PrefabNodes == null || origin == null || item.Origin >= prefab.PrefabNodes.Count) continue;
                var start = prefab.PrefabNodes[item.Origin];
                var turn = (float) (origin.Rotation - Math.PI - Math.Atan2(start.RotZ, start.RotX) + Math.PI / 2);
                PointF Place(float x, float z) =>
                    RenderHelper.RotatePoint(origin.X - start.X + x, origin.Z - start.Z + z, turn, origin.X, origin.Z);

                var all = prefab.MapPoints;
                int Lanes(int index)
                {
                    var point = all[index];
                    return point.LaneCount == -2 && index < prefab.PrefabNodes.Count && point.ControlNodeIndex != -1
                        ? prefab.PrefabNodes[point.ControlNodeIndex].LaneCount
                        : point.LaneCount;
                }
                var seen = new HashSet<string>();
                for (var i = 0; i < all.Count; i++)
                {
                    var point = all[i];
                    if (point.LaneCount == -1)
                    {
                        var order = Outline(prefab, i);
                        // Ugyanaz az alakzat minden sarkából előjön.
                        if (order.Count < 3 || !seen.Add(string.Join(",", order.OrderBy(n => n)))) continue;
                        var flags = all[order[0]].PrefabColorFlags;
                        var color = MemoryHelper.IsBitSet(flags, 1) ? 1 : MemoryHelper.IsBitSet(flags, 2) ? 2 : MemoryHelper.IsBitSet(flags, 3) ? 3 : 1;
                        polygons.U8((MemoryHelper.IsBitSet(flags, 0) ? PrefabsOver : Prefabs) + color);
                        polygons.Points(order.Select(n => Place(all[n].X, all[n].Z)).ToList());
                        polygons.Count++;
                        continue;
                    }
                    foreach (var next in point.Neighbours)
                    {
                        if (next <= i) continue; // a másik végéről már megvolt
                        var other = all[next];
                        if ((point.Hidden || other.Hidden) && prefab.PrefabNodes.Count + 1 < all.Count) continue;
                        int a = Lanes(i), b = Lanes(next);
                        if (a < 0) a = b;
                        if (b < 0) b = a;
                        if (a < 0) a = b = 1;
                        PointF p = Place(point.X, point.Z), q = Place(other.X, other.Z);
                        int x = (int) Math.Round(p.X * 10), z = (int) Math.Round(p.Y * 10);
                        int dx = (int) Math.Round(q.X * 10) - x, dz = (int) Math.Round(q.Y * 10) - z;
                        if (Math.Abs(dx) > 32000 || Math.Abs(dz) > 32000) continue;
                        pieces.U8(MemoryHelper.IsBitSet(point.PrefabColorFlags, 0) ? 1 : 0);
                        pieces.I32(x);
                        pieces.I32(z);
                        pieces.I16(dx);
                        pieces.I16(dz);
                        pieces.I16(Width(a, point.LaneOffset));
                        pieces.I16(Width(b, other.LaneOffset));
                        pieces.Count++;
                    }
                }
            }

            foreach (var road in mapper.Roads)
            {
                TsNode s = road.GetStartNode(), e = road.GetEndNode();
                if (s == null || e == null) continue;
                var line = Curve(s, e);
                if (line.Count < 2) continue;
                roads.I16((int) Math.Round(road.RoadLook.GetWidth() * 10));
                roads.Points(line);
                roads.Count++;
            }

            var known = new Dictionary<string, int>();
            foreach (var overlay in mapper.OverlayManager.GetOverlays())
            {
                if (OwnIcons.Contains(overlay.TypeName) || overlay.OverlayType == OverlayType.Company) continue;
                var bitmap = overlay.GetBitmap();
                if (bitmap == null) continue;
                var key = overlay.OverlayType + "/" + overlay.OverlayName;
                if (!known.TryGetValue(key, out var index))
                {
                    known[key] = index = images.Count++;
                    using (var memory = new MemoryStream())
                    {
                        bitmap.Save(memory, ImageFormat.Png);
                        var name = Encoding.UTF8.GetBytes(key);
                        images.I16(name.Length);
                        foreach (var c in name) images.U8(c);
                        images.I32((int) memory.Length);
                        foreach (var c in memory.ToArray()) images.U8(c);
                    }
                }
                icons.I16(index);
                icons.I32((int) Math.Round(overlay.Position.X * 10));
                icons.I32((int) Math.Round(overlay.Position.Y * 10));
                icons.Count++;
            }

            using (var file = File.Create(path))
            using (var zip = new GZipStream(file, CompressionLevel.Optimal))
            {
                zip.Write(Encoding.ASCII.GetBytes("ENMP"), 0, 4);
                zip.Write(new byte[] { 0, 0, 0, 1 }, 0, 4);
                foreach (var part in new[] { polygons, pieces, roads, images, icons }) part.WriteTo(zip);
            }
            return $"{polygons.Count} terület, {pieces.Count} csomóponti útdarab, {roads.Count} út, " +
                   $"{icons.Count} tábla ({images.Count} féle), {new FileInfo(path).Length / 1e6:F1} MB";
        }

        private static int Width(int lanes, float offset) =>
            Math.Min(65535, Math.Max(10, (int) Math.Round((Consts.LaneWidth * lanes + offset) * 10)));

        /// <summary>Egy nem út jellegű alakzat sarkai körbejárva, ahogy a ts-map is teszi.</summary>
        private static List<int> Outline(TsPrefab prefab, int first)
        {
            var order = new List<int>();
            var used = new HashSet<int>();
            var at = first;
            while (at != -1)
            {
                var next = -1;
                foreach (var neighbour in prefab.MapPoints[at].Neighbours)
                {
                    if (!used.Add(neighbour)) continue;
                    next = neighbour;
                    order.Add(neighbour);
                    break;
                }
                at = next;
            }
            return order;
        }

        /// <summary>Az út íve: annyi ponttal, hogy az eltérés 10 cm alatt maradjon.</summary>
        private static List<PointF> Curve(TsNode s, TsNode e)
        {
            var length = Math.Sqrt(Math.Pow(s.X - e.X, 2) + Math.Pow(s.Z - e.Z, 2));
            double ax = Math.Cos(s.Rotation - Math.PI / 2) * length, az = Math.Sin(s.Rotation - Math.PI / 2) * length;
            double bx = Math.Cos(e.Rotation - Math.PI / 2) * length, bz = Math.Sin(e.Rotation - Math.PI / 2) * length;
            PointF At(float t) => new PointF((float) TsRoadLook.Hermite(t, s.X, e.X, ax, bx), (float) TsRoadLook.Hermite(t, s.Z, e.Z, az, bz));
            var line = new List<PointF> { At(0) };
            void Split(float from, PointF p, float to, PointF q, int depth)
            {
                float middle = (from + to) / 2;
                var m = At(middle);
                double dx = q.X - p.X, dz = q.Y - p.Y, l = Math.Sqrt(dx * dx + dz * dz);
                var off = l < 0.01 ? 0 : Math.Abs((m.X - p.X) * dz - (m.Y - p.Y) * dx) / l;
                if (depth < 2 && length > 20 || off > 0.1 && depth < 6)
                {
                    Split(from, p, middle, m, depth + 1);
                    Split(middle, m, to, q, depth + 1);
                }
                else line.Add(q);
            }
            Split(0, line[0], 1, At(1), 0);
            return line;
        }
    }
}
