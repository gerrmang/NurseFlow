package com.nurseflow.app.core.session

/** Keeps the refresh token in memory only: the demo session ends with the process and never touches the Keystore. */
class MemoryTokenStore : TokenStore {
    @Volatile private var token: String? = null
    override suspend fun read(): String? = token
    override suspend fun write(refreshToken: String) { token = refreshToken }
    override suspend fun clear() { token = null }
}
