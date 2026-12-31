using System.Net.WebSockets;

namespace EuroNav.WindowsBridge;

/// <summary>
/// Egy csatlakozott telefon. A küldés nem várakoztatja a többieket: amíg az előző keret úton van,
/// az újat kihagyjuk; ha túl sokáig nem megy át (pl. a telefon hálózatot váltott), a kapcsolatot eldobjuk.
/// </summary>
internal sealed class TelemetryClient(WebSocket socket)
{
    private const long StuckAfterMs = 3000;
    private Task _sending = Task.CompletedTask;
    private long _startedAt;

    /// <returns>false, ha a kapcsolat halott, és el kell dobni.</returns>
    public bool Offer(byte[] message)
    {
        if (socket.State != WebSocketState.Open || _sending.IsFaulted || _sending.IsCanceled) return false;
        if (!_sending.IsCompleted) return Environment.TickCount64 - _startedAt < StuckAfterMs;
        _startedAt = Environment.TickCount64;
        try
        {
            _sending = socket.SendAsync(new ArraySegment<byte>(message), WebSocketMessageType.Text, true, CancellationToken.None);
            return true;
        }
        catch
        {
            return false;
        }
    }

    public void Abort()
    {
        // A félbemaradt küldés hibája itt már várt.
        _ = _sending.ContinueWith(t => _ = t.Exception, TaskContinuationOptions.OnlyOnFaulted);
        try { socket.Abort(); } catch { }
    }
}
