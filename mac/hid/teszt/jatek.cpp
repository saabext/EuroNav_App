// A játék szerepét játssza a hivatalos SCS SDK fejléceivel. Parancsok a bemeneten, soronként:
//   vezet | szunet | allas | fuvar | fuvar-vege | cel <méter> | ujraindit | vege
#include <dlfcn.h>
#include <poll.h>
#include <unistd.h>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <map>
#include <string>
#include <vector>

#include "scssdk_telemetry.h"
#include "eurotrucks2/scssdk_eut2.h"
#include "eurotrucks2/scssdk_telemetry_eut2.h"

struct Channel { scs_value_type_t type; scs_telemetry_channel_callback_t call; scs_context_t context; };
struct Event { scs_telemetry_event_callback_t call; scs_context_t context; };
static std::map<std::string, Channel> channels;
static std::map<scs_event_t, Event> events;

SCSAPI_VOID game_log(const scs_log_type_t, const scs_string_t text) { fprintf(stderr, "[log] %s\n", text); }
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

static scs_value_t of_float(float v) { scs_value_t r{}; r.type = SCS_VALUE_TYPE_float; r.value_float.value = v; return r; }
static scs_value_t of_u32(scs_u32_t v) { scs_value_t r{}; r.type = SCS_VALUE_TYPE_u32; r.value_u32.value = v; return r; }
static scs_value_t of_s32(scs_s32_t v) { scs_value_t r{}; r.type = SCS_VALUE_TYPE_s32; r.value_s32.value = v; return r; }
static scs_value_t of_u64(scs_u64_t v) { scs_value_t r{}; r.type = SCS_VALUE_TYPE_u64; r.value_u64.value = v; return r; }
static scs_value_t of_bool(bool v) { scs_value_t r{}; r.type = SCS_VALUE_TYPE_bool; r.value_bool.value = v; return r; }
static scs_value_t of_text(const char* v) { scs_value_t r{}; r.type = SCS_VALUE_TYPE_string; r.value_string.value = v; return r; }

static void fire(scs_event_t e, const void* data = nullptr) { events.at(e).call(e, data, events.at(e).context); }
static void send(const char* name, const scs_value_t& v) {
    const auto found = channels.find(name);
    if (found == channels.end() || found->second.type != v.type) {
        fprintf(stderr, "HIBA: nincs feliratkozás vagy más a típus: %s\n", name);
        _exit(1);
    }
    found->second.call(name, SCS_U32_NIL, &v, found->second.context);
}
static void configure(const char* id, std::vector<scs_named_value_t> values) {
    values.push_back(scs_named_value_t{});
    const scs_telemetry_configuration_t data = {id, values.data()};
    fire(SCS_TELEMETRY_EVENT_configuration, &data);
}
static scs_named_value_t named(const char* name, scs_value_t v) {
    scs_named_value_t r{};
    r.name = name;
    r.index = SCS_U32_NIL;
    r.value = v;
    return r;
}

/// Egy parancs a bemenetről; hamis, ha a megadott ideig nem jött. A bemenet vége „vege”.
static bool next_line(std::string& line, int wait) {
    static std::string buffer;
    for (;;) {
        const size_t end = buffer.find('\n');
        if (end != std::string::npos) {
            line = buffer.substr(0, end);
            buffer.erase(0, end + 1);
            return true;
        }
        pollfd in = {0, POLLIN, 0};
        if (poll(&in, 1, wait) <= 0) return false;
        char part[256];
        const ssize_t count = read(0, part, sizeof part);
        if (count <= 0) { line = "vege"; return true; }
        buffer.append(part, count);
    }
}

static double x = -46128.5;
static void place() {
    scs_value_t v{};
    v.type = SCS_VALUE_TYPE_dplacement;
    v.value_dplacement.position = {x, 58.5, -8451.25};
    v.value_dplacement.orientation.heading = 0.75f;
    send(SCS_TELEMETRY_TRUCK_CHANNEL_world_placement, v);
}

int main(int, char** argv) {
    void* lib = dlopen(argv[1], RTLD_NOW);
    if (!lib) { fprintf(stderr, "HIBA dlopen: %s\n", dlerror()); return 1; }
    auto init = (scs_result_t (*)(const scs_u32_t, const scs_telemetry_init_params_t* const))dlsym(lib, "scs_telemetry_init");
    auto stop = (void (*)())dlsym(lib, "scs_telemetry_shutdown");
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
    auto start = [&] { if (init(SCS_TELEMETRY_VERSION_1_01, &p) != SCS_RESULT_ok) { fprintf(stderr, "HIBA: init\n"); _exit(1); } };
    auto finish = [&] {
        const auto begin = std::chrono::steady_clock::now();
        stop();
        const double took = std::chrono::duration<double>(std::chrono::steady_clock::now() - begin).count();
        if (!events.empty() || !channels.empty()) { fprintf(stderr, "HIBA: maradt feliratkozás\n"); _exit(1); }
        printf("leallt %.3f\n", took);
        fflush(stdout);
    };
    start();
    printf("kesz\n");
    fflush(stdout);

    bool driving = false;
    double slowest = 0;
    for (;;) {
        std::string line;
        if (next_line(line, driving ? 16 : 100)) {
            if (line == "vege") break;
            if (line == "vezet") {
                send(SCS_TELEMETRY_CHANNEL_game_time, of_u32(3 * 1440 + 8 * 60 + 5));
                send(SCS_TELEMETRY_CHANNEL_next_rest_stop, of_s32(420));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_speed, of_float(-20.0f));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_navigation_speed_limit, of_float(25.0f));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_navigation_time, of_float(3600.0f));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_displayed_gear, of_s32(12));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_fuel, of_float(410.5f));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_fuel_average_consumption, of_float(0.25f));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_wear_wheels, of_float(0.125f));
                send(SCS_TELEMETRY_TRUCK_CHANNEL_light_low_beam, of_bool(true));
                send("trailer.0.connected", of_bool(true));
                send("trailer.0.wear.body", of_float(0.5f));
                configure(SCS_TELEMETRY_CONFIG_truck, {named("brand", of_text("Škoda")), named("name", of_text("Próba \"1\"")),
                                                       named("fuel.capacity", of_float(600)), named("rpm.limit", of_float(2100))});
                driving = true;
                place();
                fire(SCS_TELEMETRY_EVENT_started);
            } else if (line.rfind("piheno ", 0) == 0) {
                send(SCS_TELEMETRY_CHANNEL_next_rest_stop, of_s32(std::stoi(line.substr(7))));
            } else if (line == "allas") {
                send(SCS_TELEMETRY_TRUCK_CHANNEL_speed, of_float(0.0f));
            } else if (line == "szunet") {
                driving = false;
                fire(SCS_TELEMETRY_EVENT_paused);
            } else if (line == "fuvar") {
                configure(SCS_TELEMETRY_CONFIG_job, {
                    named("cargo", of_text("Őszibarack")), named("cargo.mass", of_float(15250)), named("cargo.loaded", of_bool(true)),
                    named("source.city", of_text("Győr")), named("source.company", of_text("Gnt")), named("source.company.id", of_text("gnt")),
                    named("destination.city", of_text("Dublin")), named("destination.company", of_text("Itcc")),
                    named("destination.company.id", of_text("itcc")), named("income", of_u64(19200)), named("delivery.time", of_u32(3 * 1440 + 20 * 60))});
            } else if (line == "fuvar-vege") {
                configure(SCS_TELEMETRY_CONFIG_job, {});
            } else if (line.rfind("cel ", 0) == 0) {
                send(SCS_TELEMETRY_TRUCK_CHANNEL_navigation_distance, of_float(std::stof(line.substr(4))));
            } else if (line == "ujraindit") {
                finish();
                start();
                driving = false;
                printf("kesz\n");
                fflush(stdout);
            }
        } else if (driving) {
            x += 0.5;
            const auto begin = std::chrono::steady_clock::now();
            place();
            fire(SCS_TELEMETRY_EVENT_frame_end);
            slowest = std::max(slowest, std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - begin).count());
        }
    }
    finish();
    printf("leglassabb %.3f\n", slowest);
}
