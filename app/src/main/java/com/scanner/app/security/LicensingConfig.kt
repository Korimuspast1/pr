package com.scanner.app.security

/**
 * Server endpoints used for account activation and online refresh. Kept in one
 * place so a self-hosted licence server only needs a one-line change. The
 * default points at the reference server in tools/license_server.
 */
object LicensingConfig {
    const val SERVER_BASE_URL: String = "https://licence.monoscan.app"
}
