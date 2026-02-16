/**
 *  Big Ass Fan i6 Driver (Protobuf Protocol) - FIXED VERSION
 *
 *  Copyright 2026
 *
 *  Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License. You may obtain a copy of the License at:
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 *  for the specific language governing permissions and limitations under the License.
 *
 *  FIXES:
 *  - Added connection state tracking
 *  - Added keepalive ping every 30 seconds
 *  - Better error handling - won't send on dead sockets
 *  - Exponential backoff on connection failures
 *  - Proper reconnection logic
 */

import groovy.transform.Field

metadata {
    definition(
        name: "Big Ass Fan i6",
        namespace: "community",
        author: "Community"
    ) {
        capability "Switch"
        capability "FanControl"
        capability "SwitchLevel"
        capability "TemperatureMeasurement"
        capability "Refresh"
        capability "Initialize"

        command "reverseFan"
        command "setFanDirection", [[name: "direction", type: "ENUM", constraints: ["forward", "reverse"]]]
        command "setCoolingMode"
        command "setHeatingMode"
        command "setSpeed", [[name: "fanSpeed", type: "ENUM", description: "Fan speed", constraints: ["off", "low", "medium-low", "medium", "medium-high", "high", "on", "auto"]]]
        command "setLevel", [
            [name: "level", type: "NUMBER", description: "Light brightness (0-100)", constraints: ["NUMBER"]],
            [name: "duration", type: "NUMBER", description: "Transition duration in seconds (optional)"]
        ]

        // Special mode commands
        command "enableWhoosh"
        command "disableWhoosh"
        command "enableEco"
        command "disableEco"
        command "enableAutoComfort"
        command "disableAutoComfort"
        command "enableMotionSense"
        command "disableMotionSense"
        command "enableDimToWarm"
        command "disableDimToWarm"
        
        command "setColorTemperature", [[
            name: "colorTemp", 
            type: "ENUM", 
            description: "Light color temperature",
            constraints: ["2200", "2700", "3000", "3500", "4000", "5000", "6500"]
        ]]

        attribute "fanDirection", "string"
        attribute "fanMode", "string"
        attribute "lightLevel", "number"
        attribute "colorTemperature", "number"
        attribute "whooshMode", "string"
        attribute "ecoMode", "string"
        attribute "autoComfort", "string"
        attribute "motionSense", "string"
        attribute "dimToWarm", "string"
        attribute "connectionStatus", "string"  // NEW: Track connection state
    }
}

preferences {
    section("Device Settings") {
        input name: "deviceIp", type: "text", title: "Fan IP Address", required: true
        input name: "devicePort", type: "number", title: "Fan Port", defaultValue: 31415, required: true
        input name: "pollInterval", type: "number", title: "Poll Interval (seconds)", defaultValue: 60, required: true
        input name: "keepaliveInterval", type: "number", title: "Keepalive Interval (seconds)", defaultValue: 30, required: true
        input name: "logEnable", type: "bool", title: "Enable Debug Logging", defaultValue: true
    }
}

// SLIP Protocol Constants
@Field static final byte SLIP_END = (byte)0xc0
@Field static final byte SLIP_ESC = (byte)0xdb
@Field static final byte SLIP_ESC_END = (byte)0xdc
@Field static final byte SLIP_ESC_ESC = (byte)0xdd

// Protobuf Commands
@Field static final byte[] CMD_PROBE = [0x12, 0x04, 0x1a, 0x02, 0x08, 0x03] as byte[]
@Field static final byte[] CMD_CAPABILITIES = [0x12, 0x04, 0x1a, 0x02, 0x08, 0x06] as byte[]
@Field static final byte[] CMD_FAN_ON = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xd8, 0x02, 0x01] as byte[]
@Field static final byte[] CMD_FAN_OFF = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xd8, 0x02, 0x00] as byte[]

// Protobuf Field Numbers
@Field static final int FIELD_FAN_POWER = 43
@Field static final int FIELD_FAN_DIRECTION = 44
@Field static final int FIELD_FAN_SPEED = 46
@Field static final int FIELD_AUTO_COMFORT = 47
@Field static final int FIELD_MOTION_SENSE = 52
@Field static final int FIELD_RETURN_TO_AUTO = 54
@Field static final int FIELD_WHOOSH = 58
@Field static final int FIELD_ECO = 65
@Field static final int FIELD_LIGHT_POWER = 68
@Field static final int FIELD_LIGHT_LEVEL = 69
@Field static final int FIELD_LIGHT_RETURN_TO_AUTO = 74
@Field static final int FIELD_DIM_TO_WARM = 77
@Field static final int FIELD_COLOR_TEMPERATURE = 71
@Field static final int FIELD_TEMPERATURE = 86

// Connection state tracking
@Field volatile Boolean isConnected = false
@Field volatile int reconnectAttempts = 0
@Field static final int MAX_RECONNECT_DELAY = 300  // 5 minutes max

def installed() {
    logDebug "installed()"
    state.isConnected = false
    state.reconnectAttempts = 0
    initialize()
}

def updated() {
    logDebug "updated()"
    unschedule()
    if (logEnable) runIn(1800, logsOff)
    state.reconnectAttempts = 0
    state.firstParseComplete = false  // Reset to force state update on next parse
    initialize()
}

def initialize() {
    logDebug "initialize()"
    
    // Clear debug flag so we get fresh field scan
    state.debugFieldsSeen = false
    state.firstParseComplete = false
    state.previousFields = [:]  // Initialize empty map for field tracking
    
    log.info "🔍 Field tracking active - change color temp in app to see which field changes!"
    
    // Clear any existing timers
    unschedule()
    
    // Update connection status
    updateConnectionStatus("initializing")
    
    // Close any existing connection
    disconnect()
    
    // Connect to fan
    connect()
}

def updateConnectionStatus(String status) {
    sendEvent(name: "connectionStatus", value: status)
    logDebug "Connection status: ${status}"
}

def connect() {
    if (!deviceIp) {
        log.warn "No device IP configured - skipping connection"
        updateConnectionStatus("not configured")
        return
    }

    try {
        logDebug "Connecting to ${deviceIp}:${devicePort}"
        updateConnectionStatus("connecting")
        
        interfaces.rawSocket.connect(
            deviceIp, 
            devicePort.toInteger(), 
            byteInterface: true, 
            readDelay: 200
        )
        
        // Optimistically assume connection - send probe and wait for response
        // If we get a response in parse(), we'll mark as connected
        // If we get an error in socketStatus, we'll mark as disconnected
        logDebug "Socket opened, sending initial probe..."
        runIn(2, sendInitialProbe)
        
    } catch (Exception e) {
        log.error "Connection failed: ${e.message}"
        updateConnectionStatus("connection failed")
        scheduleReconnect()
    }
}

def sendInitialProbe() {
    logDebug "Sending initial probe to test connection..."
    
    // Try to send - if this works and we get a response, we're connected
    try {
        byte[] encoded = slipEncode(CMD_PROBE)
        interfaces.rawSocket.sendMessage(hubitat.helper.HexUtils.byteArrayToHexString(encoded))
        
        // Give it 3 seconds - if we get a parse() callback, onConnected() will be called
        // Otherwise assume connection failed
        runIn(3, checkConnectionTimeout)
        
    } catch (Exception e) {
        log.error "Initial probe failed: ${e.message}"
        updateConnectionStatus("probe failed")
        scheduleReconnect()
    }
}

def checkConnectionTimeout() {
    if (!state.isConnected) {
        log.warn "Connection timeout - no response to initial probe"
        updateConnectionStatus("timeout")
        scheduleReconnect()
    }
}

def disconnect() {
    try {
        state.isConnected = false
        unschedule('scheduledRefresh')
        unschedule('keepalive')
        interfaces.rawSocket.close()
        updateConnectionStatus("disconnected")
    } catch (Exception e) {
        logDebug "Disconnect error (ignored): ${e.message}"
    }
}

def scheduleReconnect() {
    // Exponential backoff: 5s, 10s, 20s, 40s, 80s, up to MAX_RECONNECT_DELAY
    int attempts = state.reconnectAttempts ?: 0
    int delay = Math.min(5 * Math.pow(2, attempts) as int, MAX_RECONNECT_DELAY)
    
    state.reconnectAttempts = attempts + 1
    
    log.warn "Scheduling reconnect in ${delay} seconds (attempt ${attempts + 1})"
    updateConnectionStatus("reconnecting in ${delay}s")
    
    runIn(delay, connect)
}

def onConnected() {
    logDebug "Connection confirmed!"
    state.isConnected = true
    state.reconnectAttempts = 0
    updateConnectionStatus("connected")
    
    // Cancel the timeout check since we're now connected
    unschedule('checkConnectionTimeout')
    
    // Don't send initial queries here - already done in sendInitialProbe
    // Just set up the keepalive and polling timers
    
    // Start keepalive timer
    if (keepaliveInterval > 0) {
        schedule("0/${keepaliveInterval} * * * * ?", keepalive)
    }
    
    // Start polling timer
    if (pollInterval > 0) {
        runIn(pollInterval, scheduledRefresh)
    }
    
    // Send full query now to get all status
    runIn(1, sendFullQuery)
}

def sendFullQuery() {
    logDebug "Sending full status query"
    sendCapabilities()
    
    // Try multiple query types to find which returns state
    for (int i = 1; i <= 10; i++) {
        sendQuery(i)
    }
}

def keepalive() {
    if (!state.isConnected) {
        logDebug "Keepalive skipped - not connected"
        return
    }
    
    logDebug "Sending keepalive"
    sendProbe()
}

def scheduledRefresh() {
    refresh()
    
    // Reschedule for next poll
    if (pollInterval > 0 && state.isConnected) {
        runIn(pollInterval, scheduledRefresh)
    }
}

// ========================================
// Command Methods
// ========================================

def on() {
    logDebug "on()"
    if (sendCommand(CMD_FAN_ON)) {
        runIn(1, refresh)
    }
}

def off() {
    logDebug "off()"
    if (sendCommand(CMD_FAN_OFF)) {
        runIn(1, refresh)
    }
}

def setSpeed(String fanSpeed) {
    logDebug "setSpeed(${fanSpeed})"

    if (fanSpeed == "off") {
        off()
        return
    }

    int speed = 0
    switch (fanSpeed) {
        case "on":
        case "low":
            speed = 1
            break
        case "medium-low":
            speed = 2
            break
        case "medium":
            speed = 4
            break
        case "medium-high":
            speed = 5
            break
        case "high":
            speed = 7
            break
        default:
            logDebug "Unknown fan speed: ${fanSpeed}"
            return
    }

    if (sendFanSpeed(speed)) {
        runIn(1, refresh)
    }
}

def setLevel(level) {
    setLevel(level, 0)
}

def setLevel(level, duration) {
    logDebug "setLevel(${level})"

    int levelInt = level as int
    levelInt = Math.max(0, Math.min(100, levelInt))

    // i6 fans use 0-100 scale directly - send percentage as-is
    log.info "Setting light brightness to ${levelInt}%"
    
    if (sendLightLevel(levelInt)) {
        runIn(1, refresh)
    }
}

def setFanDirection(String direction) {
    logDebug "setFanDirection(${direction})"

    int dirValue = 0
    if (direction == "reverse" || direction == "counterclockwise") {
        dirValue = 1
    }

    if (sendFanDirection(dirValue)) {
        runIn(1, refresh)
    }
}

def reverseFan() {
    logDebug "reverseFan()"
    String currentDir = device.currentValue("fanDirection") ?: "forward"

    if (currentDir == "forward") {
        setFanDirection("reverse")
    } else {
        setFanDirection("forward")
    }
}

def setCoolingMode() {
    logDebug "setCoolingMode() - Setting to Forward (pushes air down)"
    setFanDirection("forward")
}

def setHeatingMode() {
    logDebug "setHeatingMode() - Setting to Reverse (pulls air up)"
    setFanDirection("reverse")
}

// ========================================
// Special Mode Commands
// ========================================

def enableWhoosh() {
    logDebug "enableWhoosh()"
    if (sendBooleanField(FIELD_WHOOSH, true)) {
        runIn(1, refresh)
    }
}

def disableWhoosh() {
    logDebug "disableWhoosh()"
    if (sendBooleanField(FIELD_WHOOSH, false)) {
        runIn(1, refresh)
    }
}

def enableEco() {
    logDebug "enableEco()"
    if (sendBooleanField(FIELD_ECO, true)) {
        runIn(1, refresh)
    }
}

def disableEco() {
    logDebug "disableEco()"
    if (sendBooleanField(FIELD_ECO, false)) {
        runIn(1, refresh)
    }
}

def enableAutoComfort() {
    logDebug "enableAutoComfort()"
    if (sendBooleanField(FIELD_AUTO_COMFORT, true)) {
        runIn(1, refresh)
    }
}

def disableAutoComfort() {
    logDebug "disableAutoComfort()"
    if (sendBooleanField(FIELD_AUTO_COMFORT, false)) {
        runIn(1, refresh)
    }
}

def enableMotionSense() {
    logDebug "enableMotionSense()"
    if (sendBooleanField(FIELD_MOTION_SENSE, true)) {
        runIn(1, refresh)
    }
}

def disableMotionSense() {
    logDebug "disableMotionSense()"
    if (sendBooleanField(FIELD_MOTION_SENSE, false)) {
        runIn(1, refresh)
    }
}

def enableDimToWarm() {
    logDebug "enableDimToWarm()"
    if (sendBooleanField(FIELD_DIM_TO_WARM, true)) {
        runIn(1, refresh)
    }
}

def disableDimToWarm() {
    logDebug "disableDimToWarm()"
    if (sendBooleanField(FIELD_DIM_TO_WARM, false)) {
        runIn(1, refresh)
    }
}

def setColorTemperature(colorTemp) {
    logDebug "setColorTemperature(${colorTemp})"
    
    // Convert string to integer if needed
    int kelvin = colorTemp as int
    
    // Validate it's one of the supported values
    List<Integer> validTemps = [2200, 2700, 3000, 3500, 4000, 5000, 6500]
    if (!validTemps.contains(kelvin)) {
        log.warn "Invalid color temperature: ${kelvin}K. Must be one of: ${validTemps}"
        return
    }
    
    log.info "Setting light color temperature to ${kelvin}K"
    if (sendColorTemperature(kelvin)) {
        runIn(1, refresh)
    }
}

def refresh() {
    logDebug "refresh()"
    
    if (!state.isConnected) {
        log.warn "Cannot refresh - not connected"
        return
    }
    
    sendProbe()
    sendCapabilities()
    
    // Try all query types to find color temperature
    log.info "Querying for color temperature data..."
    for (int i = 1; i <= 15; i++) {
        sendQuery(i)
    }
}

def sendProbe() {
    sendCommand(CMD_PROBE)
}

def sendCapabilities() {
    sendCommand(CMD_CAPABILITIES)
}

def sendQuery(int queryType) {
    byte[] cmd = [0x12, 0x04, 0x1a, 0x02, 0x08, (byte)queryType] as byte[]
    sendCommand(cmd)
}

def sendFanSpeed(int speed) {
    int speedClamped = Math.max(0, Math.min(7, speed as int))
    byte[] cmd = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xf0, 0x02, (byte)speedClamped] as byte[]
    logDebug "Sending fan speed command: ${bytesToHex(cmd)}"
    return sendCommand(cmd)
}

def sendLightLevel(int level) {
    // Clamp to 0-100 range (supports both 0-16 and 0-100 scales)
    int levelClamped = Math.max(0, Math.min(100, level as int))
    byte[] cmd = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xa8, 0x04, (byte)levelClamped] as byte[]
    logDebug "Sending light level command: ${bytesToHex(cmd)}"
    return sendCommand(cmd)
}

def sendFanDirection(int direction) {
    direction = direction == 0 ? 0 : 1
    byte[] cmd = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xe0, 0x02, (byte)direction] as byte[]
    return sendCommand(cmd)
}

def sendColorTemperature(int kelvin) {
    // Based on observations, we need to send TWO fields:
    // Field 70 = 2 (manual color temp mode)
    // Field 71 = kelvin value (2200-6500)
    
    // Field 70 tag: (70 << 3) | 0 = 560 = 0xb0 0x04
    // Field 71 tag: (71 << 3) | 0 = 568 = 0xb8 0x04
    
    byte[] field70Tag = encodeVarint(70 << 3)
    byte[] field70Value = encodeVarint(2)  // Mode = 2 (manual)
    
    byte[] field71Tag = encodeVarint(71 << 3)
    byte[] field71Value = encodeVarint(kelvin)
    
    // Calculate total payload length
    int payloadLength = field70Tag.length + field70Value.length + field71Tag.length + field71Value.length
    
    ByteArrayOutputStream cmd = new ByteArrayOutputStream()
    cmd.write(0x12)
    cmd.write(0x04 + payloadLength)  // Outer message length
    cmd.write(0x12)
    cmd.write(0x02 + payloadLength)  // Inner message length
    cmd.write(0x1a)
    cmd.write((byte)payloadLength)    // Payload length
    
    // Field 70 (mode)
    cmd.write(field70Tag)
    cmd.write(field70Value)
    
    // Field 71 (kelvin)
    cmd.write(field71Tag)
    cmd.write(field71Value)
    
    byte[] cmdBytes = cmd.toByteArray()
    log.warn "Sending color temp command (with Field 70=2): ${bytesToHex(cmdBytes)}"
    
    return sendCommand(cmdBytes)
}

def sendBooleanField(int fieldNumber, boolean value) {
    int fieldTag = (fieldNumber << 3) | 0
    byte[] fieldVarint = encodeVarint(fieldTag)
    byte valueInt = value ? (byte)1 : (byte)0

    ByteArrayOutputStream cmd = new ByteArrayOutputStream()
    cmd.write(0x12)
    cmd.write(0x07)
    cmd.write(0x12)
    cmd.write(0x05)
    cmd.write(0x1a)
    cmd.write(0x03)
    cmd.write(fieldVarint)
    cmd.write(valueInt)

    return sendCommand(cmd.toByteArray())
}

byte[] encodeVarint(int value) {
    ByteArrayOutputStream result = new ByteArrayOutputStream()

    while (value > 0x7F) {
        result.write((byte)((value & 0x7F) | 0x80))
        value >>>= 7
    }
    result.write((byte)(value & 0x7F))

    return result.toByteArray()
}

// ========================================
// SLIP Protocol Implementation
// ========================================

byte[] slipEncode(byte[] data) {
    ByteArrayOutputStream encoded = new ByteArrayOutputStream()
    encoded.write(SLIP_END)

    for (byte b : data) {
        if (b == SLIP_END) {
            encoded.write(SLIP_ESC)
            encoded.write(SLIP_ESC_END)
        } else if (b == SLIP_ESC) {
            encoded.write(SLIP_ESC)
            encoded.write(SLIP_ESC_ESC)
        } else {
            encoded.write(b)
        }
    }

    encoded.write(SLIP_END)
    return encoded.toByteArray()
}

byte[] slipDecode(byte[] data) {
    ByteArrayOutputStream decoded = new ByteArrayOutputStream()
    int i = 0

    while (i < data.length) {
        byte b = data[i]

        if (b == SLIP_END) {
            i++
            continue
        } else if (b == SLIP_ESC && i + 1 < data.length) {
            byte next = data[i + 1]
            if (next == SLIP_ESC_END) {
                decoded.write(SLIP_END)
                i += 2
                continue
            } else if (next == SLIP_ESC_ESC) {
                decoded.write(SLIP_ESC)
                i += 2
                continue
            }
        }

        decoded.write(b)
        i++
    }

    return decoded.toByteArray()
}

// ========================================
// Communication Methods - NOW WITH ERROR HANDLING
// ========================================

boolean sendCommand(byte[] command) {
    // Check if connected before sending
    if (!state.isConnected) {
        log.warn "Cannot send command - not connected"
        return false
    }
    
    try {
        byte[] encoded = slipEncode(command)

        if (logEnable) {
            logDebug "Sending: ${bytesToHex(command)}"
        }

        interfaces.rawSocket.sendMessage(hubitat.helper.HexUtils.byteArrayToHexString(encoded))
        return true
        
    } catch (Exception e) {
        log.error "Send command failed: ${e.message}"
        
        // Mark as disconnected and schedule reconnect
        state.isConnected = false
        updateConnectionStatus("send failed")
        scheduleReconnect()
        
        return false
    }
}

def parse(String message) {
    try {
        byte[] data = hubitat.helper.HexUtils.hexStringToByteArray(message)

        if (logEnable) {
            logDebug "Received ${data.length} bytes"
        }

        // If we're not yet marked as connected, this response means we ARE connected!
        if (!state.isConnected) {
            logDebug "Received first response - connection established!"
            onConnected()
        }

        byte[] decoded = slipDecode(data)

        if (decoded.length > 0) {
            parseProtobuf(decoded)
        }
    } catch (Exception e) {
        log.error "Parse error: ${e.message}"
    }
}

def parseProtobuf(byte[] data) {
    try {
        logDebug "Parsing ${data.length} bytes of protobuf data"
        
        // First time only - show raw data and what fields are present
        if (state.debugFieldsSeen != true) {
            logDebug "=== DEBUGGING: Raw protobuf data (first 200 bytes) ==="
            int dumpLen = Math.min(200, data.length)
            logDebug bytesToHex(data[0..<dumpLen] as byte[])
            
            logDebug "=== DEBUGGING: Scanning for all protobuf fields ==="
            findProtobufFieldWithDebug(data, -1, true)  // -1 = won't match, just scans
            state.debugFieldsSeen = true
        }
        
        // Track all field values for color temp discovery
        Map allFields = findAllProtobufFields(data)
        if (logEnable && allFields.size() > 0) {
            // Store previous values
            if (state.previousFields == null) {
                state.previousFields = [:]
            }
            
            // Update previousFields with any new fields from this message
            allFields.each { fieldNum, value ->
                if (!state.previousFields.containsKey(fieldNum)) {
                    // First time seeing this field - just store it, don't report
                    state.previousFields[fieldNum] = value
                } else if (state.previousFields[fieldNum] != value) {
                    // Value actually changed!
                    log.warn "🔥 FIELD CHANGED: Field ${fieldNum}: ${state.previousFields[fieldNum]} → ${value} 🔥"
                    state.previousFields[fieldNum] = value
                }
            }
        }

        // Extract all relevant fields
        Integer fanPower = findProtobufField(data, FIELD_FAN_POWER)
        Integer fanSpeed = findProtobufField(data, FIELD_FAN_SPEED)
        Integer fanDirection = findProtobufField(data, FIELD_FAN_DIRECTION)
        Integer lightPower = findProtobufField(data, FIELD_LIGHT_POWER)
        Integer lightLevel = findProtobufField(data, FIELD_LIGHT_LEVEL)
        Integer temperature = findProtobufField(data, FIELD_TEMPERATURE)
        Integer colorTemp = findProtobufField(data, FIELD_COLOR_TEMPERATURE)
        
        // Check Field 70 - might be color preset number
        Integer field70 = findProtobufField(data, 70)
        if (field70 != null) {
            log.warn "🔥 FIELD 70 = ${field70} (might be color preset!) 🔥"
        }

        Integer whoosh = findProtobufField(data, FIELD_WHOOSH)
        Integer eco = findProtobufField(data, FIELD_ECO)
        Integer autoComfort = findProtobufField(data, FIELD_AUTO_COMFORT)
        Integer motionSense = findProtobufField(data, FIELD_MOTION_SENSE)
        Integer dimToWarm = findProtobufField(data, FIELD_DIM_TO_WARM)

        logDebug "Found fields - Power:${fanPower} Speed:${fanSpeed} Dir:${fanDirection} Light:${lightLevel} Temp:${temperature} ColorTemp:${colorTemp} Field70:${field70}"
        logDebug "Special modes - Whoosh:${whoosh} Eco:${eco} AutoComfort:${autoComfort} Motion:${motionSense} DimToWarm:${dimToWarm}"

        // Force updates if this is first parse after connection
        boolean forceUpdate = (state.firstParseComplete != true)
        
        // Update fan power/switch
        if (fanPower != null) {
            String switchValue = (fanPower == 0) ? "off" : "on"
            if (forceUpdate || device.currentValue("switch") != switchValue) {
                sendEvent(name: "switch", value: switchValue)
                log.info "Fan power: ${switchValue}"
            }
        }

        // Update fan speed
        if (fanSpeed != null) {
            String speedName = convertSpeedToName(fanSpeed)
            if (forceUpdate || device.currentValue("speed") != speedName) {
                sendEvent(name: "speed", value: speedName)
                log.info "Fan speed: ${speedName} (${fanSpeed})"
            }
        }

        // Update fan direction
        if (fanDirection != null) {
            String dirName = (fanDirection == 0) ? "forward" : "reverse"
            String modeName = (fanDirection == 0) ? "Cooling (Down)" : "Heating (Up)"

            if (forceUpdate || device.currentValue("fanDirection") != dirName) {
                sendEvent(name: "fanDirection", value: dirName)
                sendEvent(name: "fanMode", value: modeName)
                log.info "Fan direction: ${dirName} - ${modeName}"
            }
        }

        // Update light level
        if (lightLevel != null) {
            // i6 fans use 0-100 scale directly
            int percentLevel = Math.max(0, Math.min(100, lightLevel as int))

            if (forceUpdate || device.currentValue("level") != percentLevel) {
                sendEvent(name: "level", value: percentLevel)
                sendEvent(name: "lightLevel", value: lightLevel)
                log.info "Light level: ${percentLevel}%"
            }
        }
        
        // Update color temperature
        if (colorTemp != null) {
            if (forceUpdate || device.currentValue("colorTemperature") != colorTemp) {
                sendEvent(name: "colorTemperature", value: colorTemp, unit: "K")
                log.info "Color temperature: ${colorTemp}K"
            }
        }
        
        // Mark first parse complete if we got any state data
        if (fanPower != null || fanSpeed != null || fanDirection != null || lightLevel != null) {
            state.firstParseComplete = true
        }

        // Update temperature
        if (temperature != null) {
            logDebug "Processing temperature: raw=${temperature}"

            double tempC = temperature / 100.0
            double tempF = tempC * 9.0 / 5.0 + 32.0

            logDebug "Converted: ${tempC}°C = ${tempF}°F"

            Double currentTemp = device.currentValue("temperature")
            logDebug "Current temp value: ${currentTemp}"

            if (forceUpdate || currentTemp == null || Math.abs((currentTemp as double) - tempF) > 0.5) {
                def tempRounded = Math.round(tempF * 10.0) / 10.0
                logDebug "Setting temperature to ${tempRounded}°F"
                sendEvent(name: "temperature", value: tempRounded, unit: "°F")
            } else {
                logDebug "Temperature change too small, not updating"
            }
        } else {
            logDebug "No temperature field found in response"
        }

        // Update special mode states
        if (whoosh != null) {
            String whooshState = (whoosh == 1) ? "enabled" : "disabled"
            if (forceUpdate || device.currentValue("whooshMode") != whooshState) {
                sendEvent(name: "whooshMode", value: whooshState)
                logDebug "Whoosh mode: ${whooshState}"
            }
        }

        if (eco != null) {
            String ecoState = (eco == 1) ? "enabled" : "disabled"
            if (forceUpdate || device.currentValue("ecoMode") != ecoState) {
                sendEvent(name: "ecoMode", value: ecoState)
                logDebug "Eco mode: ${ecoState}"
            }
        }

        if (autoComfort != null) {
            String acState = (autoComfort == 1) ? "enabled" : "disabled"
            if (forceUpdate || device.currentValue("autoComfort") != acState) {
                sendEvent(name: "autoComfort", value: acState)
                logDebug "Auto comfort: ${acState}"
            }
        }

        if (motionSense != null) {
            String msState = (motionSense == 1) ? "enabled" : "disabled"
            if (forceUpdate || device.currentValue("motionSense") != msState) {
                sendEvent(name: "motionSense", value: msState)
                logDebug "Motion sense: ${msState}"
            }
        }

        if (dimToWarm != null) {
            String dtwState = (dimToWarm == 1) ? "enabled" : "disabled"
            if (forceUpdate || device.currentValue("dimToWarm") != dtwState) {
                sendEvent(name: "dimToWarm", value: dtwState)
                logDebug "Dim to warm: ${dtwState}"
            }
        }
    } catch (Exception e) {
        log.error "parseProtobuf error: ${e.message}"
        e.printStackTrace()
    }
}

String convertSpeedToName(int speed) {
    switch (speed) {
        case 0:
            return "off"
        case 1:
            return "low"
        case 2:
            return "medium-low"
        case 3:
        case 4:
            return "medium"
        case 5:
        case 6:
            return "medium-high"
        case 7:
            return "high"
        default:
            return "medium"
    }
}

Integer findProtobufField(byte[] data, int targetField) {
    return findProtobufFieldWithDebug(data, targetField, false)
}

Map findAllProtobufFields(byte[] data) {
    Map<Integer, Integer> allFields = [:]
    findAllFieldsRecursive(data, allFields)
    return allFields
}

def findAllFieldsRecursive(byte[] data, Map<Integer, Integer> allFields) {
    int i = 0

    while (i < data.length) {
        if (i >= data.length) break

        def tagResult = parseVarint(data, i)
        if (tagResult == null) break

        int tag = tagResult.value
        i = tagResult.nextPos

        if (tag == 0) break

        int fieldNum = tag >> 3
        int wireType = tag & 0x07

        if (wireType == 0) {
            def valueResult = parseVarint(data, i)
            if (valueResult == null) break

            i = valueResult.nextPos
            
            // Store this field value
            if (!allFields.containsKey(fieldNum) || allFields[fieldNum] != valueResult.value) {
                allFields[fieldNum] = valueResult.value
            }
        }
        else if (wireType == 2) {
            def lengthResult = parseVarint(data, i)
            if (lengthResult == null) break

            int length = lengthResult.value
            i = lengthResult.nextPos

            if (i + length <= data.length) {
                byte[] nested = data[i..<(i + length)] as byte[]
                findAllFieldsRecursive(nested, allFields)
                i += length
            } else {
                break
            }
        }
        else {
            break
        }
    }
}

Integer findProtobufFieldWithDebug(byte[] data, int targetField, boolean debug) {
    int i = 0
    List<Integer> foundFields = []

    while (i < data.length) {
        if (i >= data.length) break

        def tagResult = parseVarint(data, i)
        if (tagResult == null) break

        int tag = tagResult.value
        i = tagResult.nextPos

        if (tag == 0) break

        int fieldNum = tag >> 3
        int wireType = tag & 0x07

        if (wireType == 0) {
            def valueResult = parseVarint(data, i)
            if (valueResult == null) break

            i = valueResult.nextPos
            
            if (debug && !foundFields.contains(fieldNum)) {
                foundFields.add(fieldNum)
            }

            if (fieldNum == targetField) {
                return valueResult.value
            }
        }
        else if (wireType == 2) {
            def lengthResult = parseVarint(data, i)
            if (lengthResult == null) break

            int length = lengthResult.value
            i = lengthResult.nextPos

            if (i + length <= data.length) {
                byte[] nested = data[i..<(i + length)] as byte[]
                Integer found = findProtobufFieldWithDebug(nested, targetField, debug)
                if (found != null) {
                    return found
                }
                i += length
            } else {
                break
            }
        }
        else {
            break
        }
    }
    
    if (debug && foundFields.size() > 0) {
        logDebug "Fields present in protobuf: ${foundFields.sort()}"
    }

    return null
}

Map parseVarint(byte[] data, int offset) {
    int value = 0
    int shift = 0
    int pos = offset

    while (pos < data.length) {
        int b = data[pos] & 0xFF
        value |= (b & 0x7F) << shift
        pos++

        if ((b & 0x80) == 0) {
            break
        }

        shift += 7
    }

    return [value: value, nextPos: pos]
}

// ========================================
// Socket Event Handlers - IMPROVED
// ========================================

def socketStatus(String message) {
    log.info "socketStatus: ${message}"  // Always log this, not just debug
    
    if (message.contains("receive error: Stream closed") || 
        message.contains("send error: Broken pipe") ||
        message.contains("send error: Connection reset") ||
        message.contains("Connection refused") ||
        message.contains("No route to host")) {
        
        log.warn "Socket error detected: ${message}"
        state.isConnected = false
        updateConnectionStatus("error: ${message}")
        
        // Don't reconnect immediately on every error - use backoff
        scheduleReconnect()
        
    } else if (message == "receive error: Stream is closed") {
        log.warn "Socket closed by remote"
        state.isConnected = false
        updateConnectionStatus("closed by fan")
        scheduleReconnect()
    }
    // Note: We don't check for "connection succeeded" anymore since it doesn't always fire
    // Instead we wait for parse() to be called which means we got data
}

// ========================================
// Utility Methods
// ========================================

def logsOff() {
    log.warn "Debug logging disabled"
    device.updateSetting("logEnable", [value: "false", type: "bool"])
}

def logDebug(String msg) {
    if (logEnable) {
        log.debug msg
    }
}

String bytesToHex(byte[] bytes) {
    return bytes.collect { String.format("%02x", it) }.join(" ")
}
