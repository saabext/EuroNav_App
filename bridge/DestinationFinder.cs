using Microsoft.Win32;

namespace EuroNav.WindowsBridge;

/// <summary>
/// A telemetria fuvar nélkül (és a rakomány felvételéig) csak a hátralévő távolságot közli. A cél helyét a játék
/// legfrissebb mentéséből vesszük, de csak ha a mentés a cél beállítása után készült.
/// </summary>
public sealed class DestinationFinder
{
    /// <summary>Két egymás utáni adat között ekkora eltérés (kijelzett méter) már új cél vagy újratervezés.</summary>
    private const double Jump = 2000;

    /// <summary>A mentés és a telemetria közti megengedett eltérés.</summary>
    private static readonly TimeSpan Slack = TimeSpan.FromSeconds(10);

    private readonly Func<IEnumerable<string>> _folders;
    private readonly object _lock = new();

    private double _distance = -1;
    private DateTime? _changedAt;
    private bool _paused;
    private DateTime _pausedAt;
    private DateTime _resumedAt;
    private volatile bool _needed;

    private string _readPath = string.Empty;
    private DateTime _readTime;
    private SavedDestination? _saved;

    public DestinationFinder(Func<IEnumerable<string>>? folders = null) => _folders = folders ?? SaveFolders;

    /// <summary>Minden kiolvasott keretnél hívandó; kiegészíti a játékban beállított céllal, ha ismert.</summary>
    public void Update(TelemetryFrameDto frame, DateTime now)
    {
        if (frame.GamePaused)
        {
            if (!_paused) _pausedAt = now;
            _resumedAt = now;
        }
        _paused = frame.GamePaused;

        double distance = frame.Navigation.DistanceRemainingMeters;
        if (_distance >= 0 && Math.Abs(distance - _distance) > Jump)
        {
            // Menüben vagy a térképen beállított célnál a mentés már a szünet alatt elkészülhetett. Menet közbeni
            // ugrás viszont csak újratervezés letérés miatt: attól a cél ugyanaz marad.
            bool afterPause = now - _resumedAt < TimeSpan.FromSeconds(3);
            if (afterPause) _changedAt = _pausedAt;
            else if (_distance == 0 || frame.Truck.SpeedKmh < 3) _changedAt = now;
        }
        _distance = distance;

        _needed = frame.Job.DestinationCity.Length == 0 && distance > 0;
        frame.Navigation.DestinationNeeded = _needed;
        if (!_needed) return;
        lock (_lock)
        {
            if (_saved is null || (_changedAt is { } changed && _readTime < changed - Slack)) return;
            frame.Navigation.Destination = new GpsDestinationDto
            {
                X = _saved.X,
                Z = _saved.Z,
                PickupCompanyId = _saved.PickupCompanyId,
                PickupCityId = _saved.PickupCityId,
                TargetCompanyId = _saved.TargetCompanyId,
                TargetCityId = _saved.TargetCityId
            };
        }
    }

    /// <summary>Kétmásodpercenként megnézi, van-e újabb mentés; csak akkor olvassa be, ha szükség van rá.</summary>
    public async Task WatchAsync(CancellationToken stop)
    {
        string reported = string.Empty;
        while (!stop.IsCancellationRequested)
        {
            try
            {
                if (_needed) CheckSaves();
            }
            catch (Exception ex) when (ex is not OperationCanceledException)
            {
                // Írás közben elkapott vagy ismeretlen formátumú mentés: két másodperc múlva újra.
                if (ex.Message != reported) Console.WriteLine($"[!] Mentés olvasása: {ex.Message}");
                reported = ex.Message;
            }
            await Task.Delay(2000, stop);
        }
    }

    public void CheckSaves()
    {
        string newest = string.Empty;
        DateTime time = default;
        foreach (string folder in _folders())
        {
            foreach (string save in Directory.EnumerateDirectories(folder))
            {
                string file = Path.Combine(save, "game.sii");
                var written = File.GetLastWriteTimeUtc(file); // nem létező fájlnál 1601
                if (written > time && File.Exists(file)) (newest, time) = (file, written);
            }
        }
        if (newest.Length == 0 || (newest == _readPath && time == _readTime)) return;

        byte[] data;
        using (var stream = new FileStream(newest, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
        using (var memory = new MemoryStream())
        {
            stream.CopyTo(memory);
            data = memory.ToArray();
        }
        var destination = SaveReader.Read(data);
        lock (_lock) (_saved, _readPath, _readTime) = (destination, newest, time);
        Console.WriteLine($"[i] Mentés: {Path.GetFileName(Path.GetDirectoryName(newest))} — " +
                          (destination is null ? "nincs benne GPS-cél" : $"GPS-cél: {destination.X:F0}, {destination.Z:F0}"));
    }

    /// <summary>A profilok „save” mappái: Steam Cloud és Dokumentumok.</summary>
    private static IEnumerable<string> SaveFolders()
    {
        var roots = new List<string>();
        string documents = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Euro Truck Simulator 2");
        roots.Add(Path.Combine(documents, "profiles"));
        roots.Add(Path.Combine(documents, "steam_profiles"));
        if (Registry.CurrentUser.OpenSubKey(@"Software\Valve\Steam")?.GetValue("SteamPath") is string steam)
        {
            string users = Path.Combine(steam, "userdata");
            if (Directory.Exists(users))
                roots.AddRange(Directory.EnumerateDirectories(users).Select(u => Path.Combine(u, "227300", "remote", "profiles")));
        }
        return roots.Where(Directory.Exists).SelectMany(Directory.EnumerateDirectories)
            .Select(profile => Path.Combine(profile, "save")).Where(Directory.Exists);
    }
}
