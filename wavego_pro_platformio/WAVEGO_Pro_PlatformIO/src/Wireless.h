#ifndef WIRELESS_H
#define WIRELESS_H

#include <Arduino.h>
#include <esp_now.h>
#include <WiFi.h>
#include <esp_wifi.h>
#include <ArduinoJson.h>

typedef void (*JsonCommandCallback)(const JsonDocument& jsonCmdInput);
// ESP-NOW peer filter and mode flag deliberately live in Wireless.cpp:
// declared `static` in this header every translation unit got its OWN copy,
// so T:411 flipping espnowMode from main.cpp would never have been seen by
// the receive path. (An unused broadcastAddress[] lived here too - dropped.)

class Wireless{
    public:
        bool setAP(String ssid, String password, int wifiChannel);
        bool setSTA(String ssid, String password);
        bool setWifiMode(int mode, String ap_ssid, String ap_password, int wifiChannel, String sta_ssid, String sta_password);
        int getRSSI_AP();
        int getRSSI_STA();
        String getAPIP();
        String getSTAIP();

        void espnowInit(bool longRange);
    // Dispatch payloads queued by the ESP-NOW receive callback. Called from
    // loop() so the command dispatcher never runs on the WiFi task.
    void pollJsonCommands();
        bool setEspNowMode(int mode);
        void macStringToByteArray(const String& macString, uint8_t* byteArray);
        String macToString(uint8_t mac[6]);
        uint8_t* getMac();
        bool sendEspNow(String macInput, String data);
        bool sendEspNowJson(uint8_t mac[6], const JsonDocument& jsonCmdInput);
        void setJsonCommandCallback(JsonCommandCallback callback);
        void addMacToPeerString(String macInput);
        void addMacToPeer(uint8_t mac[6]);
};

#endif