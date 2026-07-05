package com.nandbox.extension;

import com.nandbox.bots.api.Nandbox;
import com.nandbox.bots.api.NandboxClient;
import com.nandbox.bots.api.inmessages.IncomingMessage;
import com.nandbox.bots.api.util.Utils;
import com.nandbox.extension.ExtensionAdapter;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Properties;

import net.minidev.json.JSONObject;
import net.minidev.json.parser.JSONParser;

public class ExtensionCustomLogic extends ExtensionAdapter {

    private Nandbox.Api api;

    // Do NOT hardcode secrets here.
    // Load OpenWeather API key from config.properties under property name: OpenWeatherApiKey
    private String openWeatherApiKey = "";

    public static void main(String[] args) throws Exception {
        String TOKEN = "";
        Properties properties = new Properties();
        FileInputStream input = null;

        try {
            input = new FileInputStream("config.properties");
            properties.load(input);
            TOKEN = properties.getProperty("Token");
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                }
            }
        }

        NandboxClient client = NandboxClient.get();
        client.connect(TOKEN, new ExtensionCustomLogic());
    }

    @Override
    public void onConnect(Nandbox.Api api) {
        this.api = api;
        loadIntegrationConfig();
    }

    @Override
    public void onReceive(IncomingMessage incomingMsg) {
        if (incomingMsg == null) {
            return;
        }
        if (incomingMsg.getText() == null) {
            return;
        }
        if (incomingMsg.getChat() == null || incomingMsg.getChat().getId() == null) {
            return;
        }
        if (incomingMsg.getFrom() == null || incomingMsg.getFrom().getId() == null) {
            return;
        }

        String chatId = incomingMsg.getChat().getId();
        String userId = incomingMsg.getFrom().getId();
        String appId = incomingMsg.getAppId();
        Integer chatSettings = incomingMsg.getChatSettings();

        String text = incomingMsg.getText().trim();
        if (text.length() == 0) {
            return;
        }

        if (startsWithIgnoreCase(text, "/start") || startsWithIgnoreCase(text, "start")) {
            sendHelp(chatId, userId, chatSettings, appId);
            return;
        }

        if (startsWithIgnoreCase(text, "/help") || startsWithIgnoreCase(text, "help")) {
            sendHelp(chatId, userId, chatSettings, appId);
            return;
        }

        if (startsWithIgnoreCase(text, "/weather") || startsWithIgnoreCase(text, "weather")) {
            String city = extractArg(text);
            if (city == null || city.trim().length() == 0) {
                sendText(chatId, userId, chatSettings, appId, "Please provide a city name.\nExample: /weather London");
                return;
            }
            if (openWeatherApiKey == null || openWeatherApiKey.trim().length() == 0) {
                sendText(chatId, userId, chatSettings, appId,
                        "Weather API key is not configured.\nPlease set OpenWeatherApiKey in config.properties.");
                return;
            }
            String response = fetchCurrentWeather(city.trim());
            sendText(chatId, userId, chatSettings, appId, response);
            return;
        }

        // Fallback: if user types a city name directly, treat it as a weather query.
        if (openWeatherApiKey == null || openWeatherApiKey.trim().length() == 0) {
            sendHelp(chatId, userId, chatSettings, appId);
            return;
        }

        String response = fetchCurrentWeather(text);
        sendText(chatId, userId, chatSettings, appId, response);
    }

    @Override
    public void onReceive(JSONObject jsonObject) {
        // Fallback handler for unknown/unsupported bot methods.
        // Intentionally does not process menu/form submissions.
        if (jsonObject != null) {
            // No-op: keep minimal and safe.
        }
    }

    private void loadIntegrationConfig() {
        Properties properties = new Properties();
        FileInputStream input = null;
        try {
            input = new FileInputStream("config.properties");
            properties.load(input);
            String key = properties.getProperty("OpenWeatherApiKey");
            if (key != null) {
                openWeatherApiKey = key.trim();
            }
        } catch (IOException e) {
            // Do not expose details to users.
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                }
            }
        }
    }

    private void sendHelp(String chatId, String userId, Integer chatSettings, String appId) {
        String msg = "SkyScanner - Commands:\n" +
                "- /weather <city> : Get current weather\n" +
                "- /help : Show this help\n\n" +
                "Tip: You can also type a city name directly.";
        sendText(chatId, userId, chatSettings, appId, msg);
    }

    private void sendText(String chatId, String userId, Integer chatSettings, String appId, String text) {
        String reference = Utils.getUniqueId();
        api.sendText(
                chatId,
                text,
                reference,
                null,
                userId,
                new Integer(0),
                Boolean.FALSE,
                chatSettings,
                null,
                null,
                null,
                appId
        );
    }

    private String fetchCurrentWeather(String city) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            String q = URLEncoder.encode(city, "UTF-8");
            String urlStr = "https://api.openweathermap.org/data/2.5/weather?q=" + q + "&appid="
                    + URLEncoder.encode(openWeatherApiKey, "UTF-8") + "&units=metric";
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);

            int status = conn.getResponseCode();
            if (status >= 200 && status < 300) {
                in = conn.getInputStream();
            } else {
                in = conn.getErrorStream();
            }

            String body = readAll(in);

            if (status == 401) {
                return "Weather service authentication failed (invalid API key).";
            }
            if (status == 404) {
                return "City not found: " + city;
            }
            if (status < 200 || status >= 300) {
                return "Weather service error (HTTP " + status + "). Please try again later.";
            }

            if (body == null || body.trim().length() == 0) {
                return "Weather service returned an empty response.";
            }

            JSONParser parser = new JSONParser(JSONParser.MODE_PERMISSIVE);
            Object obj = parser.parse(body);
            if (!(obj instanceof JSONObject)) {
                return "Unexpected weather service response.";
            }

            JSONObject json = (JSONObject) obj;
            String name = safeToString(json.get("name"));

            JSONObject main = null;
            if (json.get("main") instanceof JSONObject) {
                main = (JSONObject) json.get("main");
            }
            JSONObject wind = null;
            if (json.get("wind") instanceof JSONObject) {
                wind = (JSONObject) json.get("wind");
            }

            String temp = main != null ? safeToString(main.get("temp")) : null;
            String feelsLike = main != null ? safeToString(main.get("feels_like")) : null;
            String humidity = main != null ? safeToString(main.get("humidity")) : null;

            String windSpeed = wind != null ? safeToString(wind.get("speed")) : null;

            String description = null;
            Object weatherObj = json.get("weather");
            if (weatherObj instanceof net.minidev.json.JSONArray) {
                net.minidev.json.JSONArray arr = (net.minidev.json.JSONArray) weatherObj;
                if (arr.size() > 0 && arr.get(0) instanceof JSONObject) {
                    JSONObject w0 = (JSONObject) arr.get(0);
                    description = safeToString(w0.get("description"));
                }
            }

            String cityLabel = (name != null && name.length() > 0) ? name : city;

            String result = "Current weather in " + cityLabel + ":";
            if (description != null && description.length() > 0) {
                result += "\n- " + capitalize(description);
            }
            if (temp != null && temp.length() > 0) {
                result += "\n- Temperature: " + temp + " \u00b0C";
            }
            if (feelsLike != null && feelsLike.length() > 0) {
                result += "\n- Feels like: " + feelsLike + " \u00b0C";
            }
            if (humidity != null && humidity.length() > 0) {
                result += "\n- Humidity: " + humidity + "%";
            }
            if (windSpeed != null && windSpeed.length() > 0) {
                result += "\n- Wind speed: " + windSpeed + " m/s";
            }
            return result;

        } catch (Exception e) {
            return "Failed to fetch weather. Please try again.";
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException e) {
                }
            }
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception e) {
                }
            }
        }
    }

    private String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuffer sb = new StringBuffer();
        String line;
        while ((line = br.readLine()) != null) {
            sb.append(line);
        }
        return sb.toString();
    }

    private String extractArg(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim();
        int sp = t.indexOf(' ');
        if (sp < 0) {
            return null;
        }
        return t.substring(sp + 1).trim();
    }

    private boolean startsWithIgnoreCase(String text, String prefix) {
        if (text == null || prefix == null) {
            return false;
        }
        if (text.length() < prefix.length()) {
            return false;
        }
        return text.substring(0, prefix.length()).toLowerCase().equals(prefix.toLowerCase());
    }

    private String safeToString(Object o) {
        if (o == null) {
            return null;
        }
        return String.valueOf(o);
    }

    private String capitalize(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.length() == 0) {
            return t;
        }
        if (t.length() == 1) {
            return t.toUpperCase();
        }
        return t.substring(0, 1).toUpperCase() + t.substring(1);
    }
}
