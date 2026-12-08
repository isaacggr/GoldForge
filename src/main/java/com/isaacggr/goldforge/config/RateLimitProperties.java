package com.isaacggr.goldforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Propriedades configuráveis de Rate Limiting para rotas públicas sensíveis
 * ({@code /auth/**} e {@code POST /users}).
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public class RateLimitProperties {

    private boolean enabled = true;
    private boolean trustForwardedHeaders = false;
    private int maxTrackedKeys = 10_000;
    private long windowSeconds = 60;
    private int loginMaxRequests = 10;
    private int verificationMaxRequests = 10;
    private int emailDispatchMaxRequests = 5;
    private int reportEmailMaxRequests = 5;
    private int installmentCreateMaxRequests = 15;
    private int dataExportMaxRequests = 2;
    private int passwordChangeMaxRequests = 5;
    private int libraryClickMaxRequests = 30;
    private int authenticatedGeneralMaxRequests = 120;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isTrustForwardedHeaders() {
        return trustForwardedHeaders;
    }

    public void setTrustForwardedHeaders(boolean trustForwardedHeaders) {
        this.trustForwardedHeaders = trustForwardedHeaders;
    }

    public int getMaxTrackedKeys() {
        return maxTrackedKeys;
    }

    public void setMaxTrackedKeys(int maxTrackedKeys) {
        this.maxTrackedKeys = Math.max(100, maxTrackedKeys);
    }

    public long getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(long windowSeconds) {
        this.windowSeconds = Math.max(1L, windowSeconds);
    }

    public int getLoginMaxRequests() {
        return loginMaxRequests;
    }

    public void setLoginMaxRequests(int loginMaxRequests) {
        this.loginMaxRequests = Math.max(1, loginMaxRequests);
    }

    public int getVerificationMaxRequests() {
        return verificationMaxRequests;
    }

    public void setVerificationMaxRequests(int verificationMaxRequests) {
        this.verificationMaxRequests = Math.max(1, verificationMaxRequests);
    }

    public int getEmailDispatchMaxRequests() {
        return emailDispatchMaxRequests;
    }

    public void setEmailDispatchMaxRequests(int emailDispatchMaxRequests) {
        this.emailDispatchMaxRequests = Math.max(1, emailDispatchMaxRequests);
    }

    public int getReportEmailMaxRequests() {
        return reportEmailMaxRequests;
    }

    public void setReportEmailMaxRequests(int reportEmailMaxRequests) {
        this.reportEmailMaxRequests = Math.max(1, reportEmailMaxRequests);
    }

    public int getInstallmentCreateMaxRequests() {
        return installmentCreateMaxRequests;
    }

    public void setInstallmentCreateMaxRequests(int installmentCreateMaxRequests) {
        this.installmentCreateMaxRequests = Math.max(1, installmentCreateMaxRequests);
    }

    public int getDataExportMaxRequests() {
        return dataExportMaxRequests;
    }

    public void setDataExportMaxRequests(int dataExportMaxRequests) {
        this.dataExportMaxRequests = Math.max(1, dataExportMaxRequests);
    }

    public int getPasswordChangeMaxRequests() {
        return passwordChangeMaxRequests;
    }

    public void setPasswordChangeMaxRequests(int passwordChangeMaxRequests) {
        this.passwordChangeMaxRequests = Math.max(1, passwordChangeMaxRequests);
    }

    public int getLibraryClickMaxRequests() {
        return libraryClickMaxRequests;
    }

    public void setLibraryClickMaxRequests(int libraryClickMaxRequests) {
        this.libraryClickMaxRequests = Math.max(1, libraryClickMaxRequests);
    }

    public int getAuthenticatedGeneralMaxRequests() {
        return authenticatedGeneralMaxRequests;
    }

    public void setAuthenticatedGeneralMaxRequests(int authenticatedGeneralMaxRequests) {
        this.authenticatedGeneralMaxRequests = Math.max(10, authenticatedGeneralMaxRequests);
    }
}
