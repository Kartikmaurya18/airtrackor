package com.aerotrack.realtime;

import com.aerotrack.config.AeroTrackProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final AircraftWebSocketHandler handler;
    private final AeroTrackProperties.Realtime cfg;

    public WebSocketConfig(AircraftWebSocketHandler handler, AeroTrackProperties props) {
        this.handler = handler;
        this.cfg = props.realtime();
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Allowed-origin check: browsers on other sites cannot open the stream.
        registry.addHandler(handler, "/ws/aircraft")
                .setAllowedOrigins(cfg.allowedOrigins().toArray(String[]::new));
    }

}
