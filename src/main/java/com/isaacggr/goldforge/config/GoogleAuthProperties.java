package com.isaacggr.goldforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Propriedades de integração com Google Identity Services (OAuth 2.0 / OIDC).
 */
@ConfigurationProperties(prefix = "app.google")
public class GoogleAuthProperties {

    private String clientId = "";

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId != null ? clientId.trim() : "";
    }
}
