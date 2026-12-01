/* ESP32-CAM firmware — WAVEGO Pro external camera module.
 *
 * Role: powered by the main ESP32, joined to the robot's WiFi AP, video
 * out over WiFi (MJPEG /stream on port 81), control/status on UART0.
 *
 * UART protocol (newline JSON, same house style as the robot):
 *   -> {"cmd":"ping"}                    -> {"cam":"pong","ip":"..."}
 *   -> {"cmd":"status"}                  -> {"cam":"status","ip":...,"uptime_ms":...}
 *   -> {"cmd":"res","w":320,"h":240}     -> reconfigures the sensor framesize
 * On WiFi join the module announces {"cam":"hello","ip":"..."} and repeats
 * it every CAM_ANNOUNCE_MS; the robot's main ESP32 turns the latest one into
 * T:901 state. Repeating matters: the robot only knows the cam exists from
 * these lines, so a one-shot hello left it reporting "no camera" after the
 * robot rebooted (or after a DHCP lease change) until the cam was power-cycled.
 *
 * Endpoints (WiFi):
 *   GET /         small status page
 *   GET /status   {"firmware","present","ip","uptime_ms","psram_free","framesize"}
 *   GET /stream   multipart/x-mixed-replace JPEG (browser <img> friendly)
 */
#include <Arduino.h>
#include <WiFi.h>
#include <WebServer.h>
#include <ArduinoJson.h>
#include "esp_camera.h"

#ifndef CAM_WIFI_SSID
#define CAM_WIFI_SSID "WAVEGO"
#endif
#ifndef CAM_WIFI_PASS
#define CAM_WIFI_PASS "12345678"
#endif

#define FIRMWARE_VERSION "espcam-0.1.0"

/* Re-announce interval: keeps the robot's camPresent/camLastSeenMs fresh. */
#define CAM_ANNOUNCE_MS 10000

WebServer server(80);
bool camReady = false;
String myIp;
unsigned long bootMs = 0;
unsigned long lastAnnounceMs = 0;
unsigned long wifiRetryMs = 0;

/* AI-Thinker ESP32-CAM pin map (SD card unused, so its pins stay free). */
#define CAM_PIN_PWDN 32
#define CAM_PIN_RESET -1
#define CAM_PIN_XCLK 0
#define CAM_PIN_SIOD 26
#define CAM_PIN_SIOC 27
#define CAM_PIN_D0 5
#define CAM_PIN_D1 18
#define CAM_PIN_D2 19
#define CAM_PIN_D3 21
#define CAM_PIN_D4 36
#define CAM_PIN_D5 39
#define CAM_PIN_D6 34
#define CAM_PIN_D7 35
#define CAM_PIN_VSYNC 25
#define CAM_PIN_HREF 23
#define CAM_PIN_PCLK 22
#define CAM_XCLK_FREQ 20000000

static bool initCamera()
{
    camera_config_t config = {};
    config.ledc_channel = LEDC_CHANNEL_0;
    config.ledc_timer = LEDC_TIMER_0;
    config.pin_d0 = CAM_PIN_D0;
    config.pin_d1 = CAM_PIN_D1;
    config.pin_d2 = CAM_PIN_D2;
    config.pin_d3 = CAM_PIN_D3;
    config.pin_d4 = CAM_PIN_D4;
    config.pin_d5 = CAM_PIN_D5;
    config.pin_d6 = CAM_PIN_D6;
    config.pin_d7 = CAM_PIN_D7;
    config.pin_xclk = CAM_PIN_XCLK;
    config.pin_pclk = CAM_PIN_PCLK;
    config.pin_vsync = CAM_PIN_VSYNC;
    config.pin_href = CAM_PIN_HREF;
    config.pin_sccb_sda = CAM_PIN_SIOD;
    config.pin_sccb_scl = CAM_PIN_SIOC;
    config.pin_pwdn = CAM_PIN_PWDN;
    config.pin_reset = CAM_PIN_RESET;
    config.xclk_freq_hz = CAM_XCLK_FREQ;
    config.pixel_format = PIXFORMAT_JPEG;
    config.grab_mode = CAMERA_GRAB_WHEN_EMPTY;
    /* The module carries PSRAM: frame buffers live there, QVGA/QCIF in SRAM. */
    config.fb_location = CAMERA_FB_IN_PSRAM;
    config.frame_size = FRAMESIZE_QVGA;
    config.jpeg_quality = 12;
    config.fb_count = 2;
    if (psramFound()) {
        config.jpeg_quality = 10;
    } else {
        config.fb_location = CAMERA_FB_IN_DRAM;
        config.fb_count = 1;
        config.frame_size = FRAMESIZE_QVGA;
    }
    esp_err_t err = esp_camera_init(&config);
    if (err != ESP_OK) {
        Serial.printf("camera init failed: 0x%x\n", (int)err);
        return false;
    }
    return true;
}

static int frameSizeFor(int w)
{
    if (w <= 96) return FRAMESIZE_96X96;
    if (w <= 160) return FRAMESIZE_QQVGA;
    if (w <= 320) return FRAMESIZE_QVGA;
    if (w <= 640) return FRAMESIZE_VGA;
    if (w <= 800) return FRAMESIZE_SVGA;
    return FRAMESIZE_VGA;
}

static String statusJson()
{
    JsonDocument d;
    d["firmware"] = FIRMWARE_VERSION;
    d["present"] = camReady;
    d["ip"] = myIp;
    d["uptime_ms"] = millis() - bootMs;
    d["psram_free"] = psramFound() ? ESP.getFreePsram() : 0;
    camera_fb_t *fb = esp_camera_fb_get();
    if (fb) {
        d["width"] = fb->width;
        d["height"] = fb->height;
        d["framesize"] = fb->width;
        esp_camera_fb_return(fb);
    } else {
        d["width"] = 0;
        d["height"] = 0;
    }
    String out;
    serializeJson(d, out);
    return out;
}

/* UART command loop: one JSON line in, one answer line out. */
static void uartCtrl()
{
    static String buf;
    while (Serial.available() > 0) {
        char ch = Serial.read();
        if (ch == '\n') {
            JsonDocument doc;
            if (deserializeJson(doc, buf) == DeserializationError::Ok) {
                const char *cmd = doc["cmd"];
                if (cmd != nullptr) {
                    if (strcmp(cmd, "ping") == 0) {
                        JsonDocument r;
                        r["cam"] = "pong";
                        r["ip"] = myIp;
                        String line;
                        serializeJson(r, line);
                        Serial.println(line);
                    } else if (strcmp(cmd, "status") == 0) {
                        Serial.println(statusJson());
                    } else if (strcmp(cmd, "res") == 0) {
                        int w = doc["w"] | 320;
                        int h = doc["h"] | 240;
                        if (camReady) {
                            sensor_t *s = esp_camera_sensor_get();
                            if (s != nullptr) {
                                s->set_framesize(s, (framesize_t)frameSizeFor(w));
                            }
                        }
                        JsonDocument r;
                        r["cam"] = "res";
                        r["w"] = w;
                        r["h"] = h;
                        String line;
                        serializeJson(r, line);
                        Serial.println(line);
                    }
                }
            }
            buf = "";
        } else if (buf.length() < 200) {
            buf += ch;
        }
    }
}

/* MJPEG loop: also drains UART between frames so ping/status/res stay
 * answered while a browser is watching. */
static void streamLoop(WiFiClient &client)
{
    client.print("HTTP/1.1 200 OK\r\n"
                 "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n\r\n");
    while (client.connected()) {
        uartCtrl();
        camera_fb_t *fb = esp_camera_fb_get();
        if (!fb) {
            delay(10);
            continue;
        }
        client.printf("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: %u\r\n\r\n",
                      (unsigned)fb->len);
        client.write(fb->buf, fb->len);
        client.print("\r\n");
        esp_camera_fb_return(fb);
    }
}

static void handleRoot()
{
    server.send(200, "text/html",
                "<!DOCTYPE html><html><body style=\"background:#111;color:#ccc;"
                "font-family:sans-serif;text-align:center;padding-top:2em\">"
                "<h2>WAVEGO ESP32-CAM</h2><p id=\"s\">loading…</p>"
                "<img src=\"/stream\" style=\"max-width:100%;border-radius:8px\">"
                "<script>fetch('/status').then(r=>r.json()).then(j=>"
                "document.getElementById('s').textContent=j.firmware+' · '+j.ip+"
                "' · '+j.width+'x'+j.height);</script></body></html>");
}

static void handleStatus()
{
    server.send(200, "application/json", statusJson());
}

static void handleStream()
{
    WiFiClient client = server.client();
    streamLoop(client);
}

/* Announce our IP to the robot (it turns this into T:901 state). Called once
 * on connect and then every CAM_ANNOUNCE_MS - see the header comment. */
static void announceHello()
{
    JsonDocument r;
    r["cam"] = "hello";
    r["ip"] = myIp;
    String line;
    serializeJson(r, line);
    Serial.println(line);
    lastAnnounceMs = millis();
}

void setup()
{
    bootMs = millis();
    Serial.begin(115200);
    Serial.println("espcam booting…");

    camReady = initCamera();
    Serial.printf("camera: %s\n", camReady ? "ready" : "FAILED");

    WiFi.mode(WIFI_STA);
    WiFi.begin(CAM_WIFI_SSID, CAM_WIFI_PASS);
    Serial.printf("joining %s", CAM_WIFI_SSID);
    unsigned long t0 = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - t0 < 20000) {
        delay(250);
        Serial.print(".");
    }
    Serial.println();
    if (WiFi.status() == WL_CONNECTED) {
        myIp = WiFi.localIP().toString();
        Serial.printf("joined, ip=%s\n", myIp.c_str());
        /* Announce to the robot so it can report us over T:901. */
        announceHello();
    } else {
        Serial.println("wifi join FAILED (will keep retrying)");
    }

    server.on("/", handleRoot);
    server.on("/status", handleStatus);
    server.on("/stream", handleStream);
    server.begin();
}

void loop()
{
    /* Rejoin the AP if we lost it. */
    if (WiFi.status() != WL_CONNECTED) {
        if (millis() - wifiRetryMs > 10000) {
            wifiRetryMs = millis();
            WiFi.reconnect();
        }
        return;
    }
    /* Keep the robot's camPresent fresh, and re-announce whenever our IP may
     * have changed (a reconnect after an outage gets a fresh DHCP lease). */
    myIp = WiFi.localIP().toString();
    if (millis() - lastAnnounceMs >= CAM_ANNOUNCE_MS) {
        announceHello();
    }

    uartCtrl();
    server.handleClient();
}
