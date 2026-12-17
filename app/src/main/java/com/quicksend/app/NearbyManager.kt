package com.quicksend.app

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.Strategy

/**
 * Thin wrapper around Google Nearby Connections (the engine behind Quick Share).
 * Completely offline: BLE for discovery + Wi-Fi Direct for the actual transfer.
 */
class NearbyManager(context: Context) {

    companion object {
        const val SERVICE_ID = "com.quicksend.app"
    }

    private val client = Nearby.getConnectionsClient(context.applicationContext)
    private val strategy: Strategy = Strategy.P2P_STAR

    fun startAdvertising(
        localName: String,
        onConnectionInitiated: (endpointId: String, info: ConnectionInfo) -> Unit,
        onConnectionResult: (endpointId: String, resolution: ConnectionResolution) -> Unit,
        onDisconnected: (endpointId: String) -> Unit
    ) {
        val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
        client.startAdvertising(
            localName, SERVICE_ID,
            wrapLifecycle(onConnectionInitiated, onConnectionResult, onDisconnected),
            options
        )
    }

    fun startDiscovery(
        onEndpointFound: (endpointId: String, name: String) -> Unit,
        onEndpointLost: (endpointId: String) -> Unit
    ) {
        val options = DiscoveryOptions.Builder().setStrategy(strategy).build()
        client.startDiscovery(SERVICE_ID, object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                onEndpointFound(endpointId, info.endpointName)
            }
            override fun onEndpointLost(endpointId: String) {
                onEndpointLost(endpointId)
            }
        }, options)
    }

    private fun wrapLifecycle(
        onConnectionInitiated: (String, ConnectionInfo) -> Unit,
        onConnectionResult: (String, ConnectionResolution) -> Unit,
        onDisconnected: (String) -> Unit
    ): ConnectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, connectionInfo: ConnectionInfo) {
            onConnectionInitiated(endpointId, connectionInfo)
        }
        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            onConnectionResult(endpointId, resolution)
        }
        override fun onDisconnected(endpointId: String) {
            onDisconnected(endpointId)
        }
    }

    fun requestConnection(
        remoteName: String,
        endpointId: String,
        onConnectionInitiated: (String, ConnectionInfo) -> Unit,
        onConnectionResult: (String, ConnectionResolution) -> Unit,
        onDisconnected: (String) -> Unit
    ) {
        client.requestConnection(
            remoteName, endpointId,
            wrapLifecycle(onConnectionInitiated, onConnectionResult, onDisconnected)
        )
    }

    fun accept(endpointId: String, callback: PayloadCallback) = client.acceptConnection(endpointId, callback)

    fun reject(endpointId: String) = client.rejectConnection(endpointId)

    fun send(endpointId: String, payload: Payload) = client.sendPayload(endpointId, payload)

    fun stopAdvertising() = client.stopAdvertising()
    fun stopDiscovery() = client.stopDiscovery()
    fun stopAll() = client.stopAllEndpoints()
}
