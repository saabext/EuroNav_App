using System.Buffers.Binary;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text;

namespace EuroNav.WindowsBridge;

/// <summary>A játékban beállított GPS-cél egy mentésből. Az azonosítók csak fel nem vett fuvarnál ismertek.</summary>
public sealed record SavedDestination(
    double X, double Z, string PickupCompanyId, string PickupCityId, string TargetCompanyId, string TargetCityId);

/// <summary>
/// A game.sii mentés (ScsC: AES-256-CBC és zlib; benne BSII bináris egységek) kiolvasása. Csak olvas.
/// A mezők sorrendjét és típusát a fájl maga írja le, ezért a számunkra érdektelen egységeket átugorjuk.
/// </summary>
public static class SaveReader
{
    private static readonly byte[] Key = Convert.FromHexString("2a5fcb1791d22fb60245b3d8369ed0b2c27371563fbf1f3c9edf6b11825a5d0a");

    private sealed record Field(uint Type, string Name);

    private sealed record Unit(string Name, List<Field> Fields);

    /// <returns>null, ha a mentésben nincs beállított cél</returns>
    public static SavedDestination? Read(byte[] file)
    {
        var data = Unpack(file);
        if (data.Length < 8 || data[0] != 'B' || data[1] != 'S' || data[2] != 'I' || data[3] != 'I')
            throw new InvalidDataException("Nem bináris mentés");
        uint version = BinaryPrimitives.ReadUInt32LittleEndian(data.AsSpan(4));
        int at = 8;

        uint U32() { var v = BinaryPrimitives.ReadUInt32LittleEndian(data.AsSpan(at)); at += 4; return v; }
        ulong U64() { var v = BinaryPrimitives.ReadUInt64LittleEndian(data.AsSpan(at)); at += 8; return v; }
        string Text() { int n = (int)U32(); var v = Encoding.UTF8.GetString(data, at, n); at += n; return v; }
        string Id()
        {
            int parts = data[at++];
            if (parts == 255) return "_" + U64().ToString("x");
            var names = new string[parts];
            for (int i = 0; i < parts; i++) names[i] = Token(U64());
            return string.Join('.', names);
        }

        int Size(uint type) => type switch
        {
            0x35 => 1,
            0x29 or 0x2b => 2,
            0x05 or 0x25 or 0x27 or 0x2f or 0x37 => 4,
            0x03 or 0x07 or 0x31 or 0x33 or 0x41 => 8,
            0x09 or 0x11 => 12,
            0x17 => 16,
            0x19 => version > 1 ? 32 : 28,
            _ => 0
        };

        void SkipOne(uint type)
        {
            int size = Size(type);
            if (size > 0) at += size;
            else if (type == 0x01) { int n = (int)U32(); at += n; }
            else if (type is 0x39 or 0x3b or 0x3d) { int n = data[at++]; at += n == 255 ? 8 : 8 * n; }
            else throw new InvalidDataException($"Ismeretlen mezőtípus: {type:x}");
        }

        void Skip(uint type)
        {
            if (Size(type) > 0 || type is 0x01 or 0x39 or 0x3b or 0x3d) { SkipOne(type); return; }
            int count = (int)U32();
            int size = Size(type - 1);
            if (size > 0) at += count * size;
            else for (int i = 0; i < count; i++) SkipOne(type - 1);
        }

        static bool IsId(uint type) => type is 0x39 or 0x3b or 0x3d;
        static bool IsIdList(uint type) => type is 0x3a or 0x3c or 0x3e;

        var units = new Dictionary<uint, Unit>();
        var waypoints = new Dictionary<string, (double X, double Z)>();
        var jobs = new Dictionary<string, (string Source, string Target)>();
        string? last = null, job = null;
        bool economySeen = false, playerSeen = false;
        while (at < data.Length)
        {
            uint kind = U32();
            if (kind == 0)
            {
                if (data[at++] == 0) break;
                uint number = U32();
                string name = Text();
                var fields = new List<Field>();
                for (uint type = U32(); type != 0; type = U32())
                {
                    fields.Add(new Field(type, Text()));
                    if (type != 0x37) continue;
                    for (uint n = U32(); n > 0; n--) { U32(); Text(); }
                }
                units[number] = new Unit(name, fields);
                continue;
            }

            var unit = units[kind];
            string id = Id();
            bool economy = unit.Name == "economy" && !economySeen, player = unit.Name == "player" && !playerSeen;
            economySeen |= economy;
            playerSeen |= player;
            string source = string.Empty, target = string.Empty;
            foreach (var (type, name) in unit.Fields)
            {
                if (economy && name == "stored_gps_ahead_waypoints" && IsIdList(type))
                {
                    for (uint n = U32(); n > 0; n--) last = Id(); // az utolsó a végcél
                }
                else if (player && name == "selected_job" && IsId(type)) job = Id();
                else if (unit.Name == "job_info" && name == "source_company" && IsId(type)) source = Id();
                else if (unit.Name == "job_info" && name == "target_company" && IsId(type)) target = Id();
                else if (unit.Name == "gps_waypoint_storage" && name == "nav_node_position" && type == 0x11)
                {
                    // Fixpontos koordináta: 1/256 méter.
                    int x = (int)U32();
                    U32();
                    waypoints[id] = (x / 256.0, (int)U32() / 256.0);
                }
                else Skip(type);
            }
            if (unit.Name == "job_info") jobs[id] = (source, target);
        }

        if (last is null || !waypoints.TryGetValue(last, out var point)) return null;
        var (from, to) = job is not null && jobs.TryGetValue(job, out var found) ? found : (string.Empty, string.Empty);
        return new SavedDestination(point.X, point.Z, Part(from, 2), Part(from, 3), Part(to, 2), Part(to, 3));
    }

    /// <summary>company.volatile.gnt.uppsala → gnt, uppsala</summary>
    private static string Part(string id, int index)
    {
        var parts = id.Split('.');
        return parts.Length == 4 && parts[0] == "company" ? parts[index] : string.Empty;
    }

    private static byte[] Unpack(byte[] file)
    {
        if (file.Length < 56) throw new InvalidDataException("Csonka mentés");
        if (Encoding.ASCII.GetString(file, 0, 4) != "ScsC") return file;
        using var aes = Aes.Create();
        aes.Key = Key;
        var packed = aes.DecryptCbc(file.AsSpan(56), file.AsSpan(36, 16));
        using var zip = new ZLibStream(new MemoryStream(packed), CompressionMode.Decompress);
        using var data = new MemoryStream();
        zip.CopyTo(data);
        return data.ToArray();
    }

    private static string Token(ulong value)
    {
        const string letters = "0123456789abcdefghijklmnopqrstuvwxyz_";
        value &= long.MaxValue;
        var text = new StringBuilder();
        for (; value != 0; value /= 38) if (value % 38 is var n and > 0) text.Append(letters[(int)n - 1]);
        return text.ToString();
    }
}
