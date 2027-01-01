// A játék szerepét játssza a hivatalos SCS SDK fejléceivel: betölti a bővítményt, adatokat küld neki,
// majd ellenőrzi a fájlt. Használat: jatek <bővítmény> ; a HOME egy üres mappa legyen.
#include <dlfcn.h>
#include <unistd.h>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <map>
#include <sstream>
#include <string>

#include "scssdk_telemetry.h"
#include "eurotrucks2/scssdk_eut2.h"
#include "eurotrucks2/scssdk_telemetry_eut2.h"

struct Channel { scs_value_type_t type; scs_telemetry_channel_callback_t call; scs_context_t context; };
struct Event { scs_telemetry_event_callback_t call; scs_context_t context; };
static std::map<std::string, Channel> channels;
static std::map<scs_event_t, Event> events;

SCSAPI_VOID game_log(const scs_log_type_t, const scs_string_t text) { printf("[log] %s\n", text); }
SCSAPI_RESULT add_event(const scs_event_t e, const scs_telemetry_event_callback_t c, const scs_context_t x) {
    events[e] = {c, x};
    return SCS_RESULT_ok;
}
SCSAPI_RESULT del_event(const scs_event_t e) { return events.erase(e) ? SCS_RESULT_ok : SCS_RESULT_not_found; }
SCSAPI_RESULT add_channel(const scs_string_t n, const scs_u32_t, const scs_value_type_t t, const scs_u32_t,
                          const scs_telemetry_channel_callback_t c, const scs_context_t x) {
    channels[n] = {t, c, x};
    return SCS_RESULT_ok;
}
SCSAPI_RESULT del_channel(const scs_string_t n, const scs_u32_t, const scs_value_type_t) {
    return channels.erase(n) ? SCS_RESULT_ok : SCS_RESULT_not_found;
}

static void check(bool ok, const char* what) {
    printf("%s %s\n", ok ? "OK  " : "HIBA", what);
    if (!ok) exit(1);
}
static void fire(scs_event_t e) { events.at(e).call(e, nullptr, events.at(e).context); }
static void send(const char* name, const scs_value_t& v) {
    const Channel& c = channels.at(name);
    check(c.type == v.type, name);
    c.call(name, SCS_U32_NIL, &v, c.context);
}

int main(int, char** argv) {
    void* lib = dlopen(argv[1], RTLD_NOW);
    if (!lib) { printf("HIBA dlopen: %s\n", dlerror()); return 1; }
    auto init = (scs_result_t (*)(const scs_u32_t, const scs_telemetry_init_params_t* const))dlsym(lib, "scs_telemetry_init");
    auto stop = (void (*)())dlsym(lib, "scs_telemetry_shutdown");
    check(init && stop, "exportált függvények");

    scs_telemetry_init_params_v101_t p;
    memset(&p, 0, sizeof p);
    p.common.game_name = "Euro Truck Simulator 2";
    p.common.game_id = SCS_GAME_ID_EUT2;
    p.common.game_version = SCS_TELEMETRY_EUT2_GAME_VERSION_CURRENT;
    p.common.log = game_log;
    p.register_for_event = add_event;
    p.unregister_from_event = del_event;
    p.register_for_channel = add_channel;
    p.unregister_from_channel = del_channel;
    check(init(SCS_TELEMETRY_VERSION_1_01, &p) == SCS_RESULT_ok, "indulás");

    fire(SCS_TELEMETRY_EVENT_started);
    scs_value_t v;
    memset(&v, 0, sizeof v);
    v.type = SCS_VALUE_TYPE_u32;
    v.value_u32.value = 3 * 1440 + 8 * 60 + 5;
    send(SCS_TELEMETRY_CHANNEL_game_time, v);
    v.type = SCS_VALUE_TYPE_float;
    v.value_float.value = 20.0f;
    send(SCS_TELEMETRY_TRUCK_CHANNEL_speed, v);
    memset(&v, 0, sizeof v);
    v.type = SCS_VALUE_TYPE_dplacement;
    v.value_dplacement.position.x = -5600.5;
    v.value_dplacement.position.y = 12.25;
    v.value_dplacement.position.z = 1234.5;
    v.value_dplacement.orientation.heading = 0.25f;
    send(SCS_TELEMETRY_TRUCK_CHANNEL_world_placement, v);
    const auto begin = std::chrono::steady_clock::now();
    for (int i = 0; i < 25; i++) { fire(SCS_TELEMETRY_EVENT_frame_end); usleep(100000); }
    const int seconds = (int)std::chrono::duration<double>(std::chrono::steady_clock::now() - begin).count();
    fire(SCS_TELEMETRY_EVENT_paused);
    fire(SCS_TELEMETRY_EVENT_frame_end);
    stop();
    check(events.empty() && channels.empty(), "leállás, minden leiratkozva");

    std::ifstream in(std::string(getenv("HOME")) + "/EuroNav-proba.txt");
    std::stringstream all;
    all << in.rdbuf();
    const std::string text = all.str();
    printf("%s", text.c_str());
    const std::string line = "játékidő 08:05 | 72.0 km/h | x=-5600.5 y=12.2 z=1234.5 irány=0.2500\n";
    int count = 0;
    for (size_t at = 0; (at = text.find(line, at)) != std::string::npos; at++) count++;
    // Lassú gépen a képkockák csúszhatnak, ezért a ténylegesen eltelt időhöz mérünk.
    check(count >= 2 && count <= seconds + 1, "másodpercenként egy helyes sor");
    check(text.find("-- szünet --\n=== vége ===") != std::string::npos, "szünetben nem ír");
}
