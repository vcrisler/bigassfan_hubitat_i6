/**
 *  Big Ass Fan i6 Driver (Protobuf Protocol)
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
 *  Based on protocol reverse-engineering from:
 *  https://github.com/oogje/homebridge-i6-bigAssFans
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

        attribute "fanDirection", "string"
        attribute "fanMode", "string"
        attribute "lightLevel", "number"
        attribute "whooshMode", "string"
        attribute "ecoMode", "string"
        attribute "autoComfort", "string"
        attribute "motionSense", "string"
        attribute "dimToWarm", "string"
    }
}

preferences {
    section("Device Settings") {
        input name: "deviceIp", type: "text", title: "Fan IP Address", required: true
        input name: "devicePort", type: "number", title: "Fan Port", defaultValue: 31415, required: true
        input name: "pollInterval", type: "number", title: "Poll Interval (seconds)", defaultValue: 60, required: true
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
@Field static final int FIELD_FAN_POWER = 43      // 0=off, 1=on, 2=auto
@Field static final int FIELD_FAN_DIRECTION = 44  // 0=clockwise, 1=counterclockwise
@Field static final int FIELD_FAN_SPEED = 46      // 1-7
@Field static final int FIELD_AUTO_COMFORT = 47   // boolean - auto comfort mode
@Field static final int FIELD_MOTION_SENSE = 52   // boolean - motion sensing
@Field static final int FIELD_RETURN_TO_AUTO = 54 // boolean - return to auto after manual
@Field static final int FIELD_WHOOSH = 58         // boolean - whoosh mode
@Field static final int FIELD_ECO = 65            // boolean - eco mode
@Field static final int FIELD_LIGHT_POWER = 68    // 0=off, 1=on, 2=auto
@Field static final int FIELD_LIGHT_LEVEL = 69    // 0-16
@Field static final int FIELD_LIGHT_RETURN_TO_AUTO = 74 // boolean - light return to auto
@Field static final int FIELD_DIM_TO_WARM = 77    // boolean - dim to warm (i6 only)
@Field static final int FIELD_TEMPERATURE = 86    // Celsius * 100

def installed() {
    logDebug "installed()"
    initialize()
}

def updated() {
    logDebug "updated()"
    unschedule()
    if (logEnable) runIn(1800, logsOff)
    initialize()
}

def initialize() {
    logDebug "initialize()"

    // Close any existing connection
    try {
        interfaces.rawSocket.close()
    } catch (Exception e) {
        // Ignore
    }

    // Connect to fan
    connect()

    // Schedule polling using runIn instead of cron
    if (pollInterval > 0) {
        runIn(pollInterval, scheduledRefresh)
    }
}

def scheduledRefresh() {
    refresh()

    // Reschedule for next poll
    if (pollInterval > 0) {
        runIn(pollInterval, scheduledRefresh)
    }
}

def connect() {
    if (!deviceIp) {
        log.warn "No device IP configured - skipping connection"
        return
    }

    try {
        logDebug "Connecting to ${deviceIp}:${devicePort}"
        interfaces.rawSocket.connect(deviceIp, devicePort.toInteger(), byteInterface: true, readDelay: 200)

        // Wait a moment then send initial query
        runIn(2, sendProbe)
    } catch (Exception e) {
        log.error "Connection failed: ${e.message}"
    }
}

def disconnect() {
    try {
        interfaces.rawSocket.close()
    } catch (Exception e) {
        // Ignore
    }
}

// ========================================
// Command Methods
// ========================================

def on() {
    logDebug "on()"
    sendCommand(CMD_FAN_ON)
    // Don't update state here - wait for response
    runIn(1, refresh)
}

def off() {
    logDebug "off()"
    sendCommand(CMD_FAN_OFF)
    // Don't update state here - wait for response
    runIn(1, refresh)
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

    sendFanSpeed(speed)
    runIn(1, refresh)
}

def setLevel(level) {
    setLevel(level, 0)
}

def setLevel(level, duration) {
    logDebug "setLevel(${level})"

    // Convert to integer and clamp to 0-100
    int levelInt = level as int
    levelInt = Math.max(0, Math.min(100, levelInt))

    // Convert to Haiku light level (0-16)
    int haikuLevel = Math.round((levelInt as double) / 6.25) as int

    sendLightLevel(haikuLevel)
    runIn(1, refresh)
}

def setFanDirection(String direction) {
    logDebug "setFanDirection(${direction})"

    int dirValue = 0
    if (direction == "reverse" || direction == "counterclockwise") {
        dirValue = 1
    }

    sendFanDirection(dirValue)
    runIn(1, refresh)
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
    logDebug "setHeatingMode() - Setting to Reverse (pulls air up, redistributes warm air)"
    setFanDirection("reverse")
}

// ========================================
// Special Mode Commands
// ========================================

def enableWhoosh() {
    logDebug "enableWhoosh() - Whoosh mode mimics natural breezes"
    sendBooleanField(FIELD_WHOOSH, true)
    runIn(1, refresh)
}

def disableWhoosh() {
    logDebug "disableWhoosh()"
    sendBooleanField(FIELD_WHOOSH, false)
    runIn(1, refresh)
}

def enableEco() {
    logDebug "enableEco() - Energy saving mode"
    sendBooleanField(FIELD_ECO, true)
    runIn(1, refresh)
}

def disableEco() {
    logDebug "disableEco()"
    sendBooleanField(FIELD_ECO, false)
    runIn(1, refresh)
}

def enableAutoComfort() {
    logDebug "enableAutoComfort() - Fan adjusts based on comfort settings"
    sendBooleanField(FIELD_AUTO_COMFORT, true)
    runIn(1, refresh)
}

def disableAutoComfort() {
    logDebug "disableAutoComfort()"
    sendBooleanField(FIELD_AUTO_COMFORT, false)
    runIn(1, refresh)
}

def enableMotionSense() {
    logDebug "enableMotionSense() - Fan responds to occupancy"
    sendBooleanField(FIELD_MOTION_SENSE, true)
    runIn(1, refresh)
}

def disableMotionSense() {
    logDebug "disableMotionSense()"
    sendBooleanField(FIELD_MOTION_SENSE, false)
    runIn(1, refresh)
}

def enableDimToWarm() {
    logDebug "enableDimToWarm() - Light gets warmer as you dim"
    sendBooleanField(FIELD_DIM_TO_WARM, true)
    runIn(1, refresh)
}

def disableDimToWarm() {
    logDebug "disableDimToWarm()"
    sendBooleanField(FIELD_DIM_TO_WARM, false)
    runIn(1, refresh)
}

def refresh() {
    logDebug "refresh()"
    sendProbe()
    sendCapabilities()

    // Try additional query types that might contain state
    sendQuery(1)  // Configuration
    sendQuery(2)  // Network settings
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
    // Command: [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xf0, 0x02, <speed>]
    int speedClamped = Math.max(0, Math.min(7, speed as int))
    byte[] cmd = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xf0, 0x02, (byte)speedClamped] as byte[]
    sendCommand(cmd)
}

def sendLightLevel(int level) {
    // Command: [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xa8, 0x04, <level>]
    int levelClamped = Math.max(0, Math.min(16, level as int))
    byte[] cmd = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xa8, 0x04, (byte)levelClamped] as byte[]
    sendCommand(cmd)
}

def sendFanDirection(int direction) {
    // Command: [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xe0, 0x02, <direction>]
    // 0 = clockwise/forward, 1 = counterclockwise/reverse
    direction = direction == 0 ? 0 : 1
    byte[] cmd = [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, 0xe0, 0x02, (byte)direction] as byte[]
    sendCommand(cmd)
}

def sendBooleanField(int fieldNumber, boolean value) {
    // Command format: [0x12, 0x07, 0x12, 0x05, 0x1a, 0x03, <field_varint>, <value>]
    // Field number is encoded as: (fieldNumber << 3) | wireType
    // For boolean/varint, wireType = 0

    int fieldTag = (fieldNumber << 3) | 0
    byte[] fieldVarint = encodeVarint(fieldTag)

    byte valueInt = value ? (byte)1 : (byte)0

    // Build command
    ByteArrayOutputStream cmd = new ByteArrayOutputStream()
    cmd.write(0x12)
    cmd.write(0x07)
    cmd.write(0x12)
    cmd.write(0x05)
    cmd.write(0x1a)
    cmd.write(0x03)
    cmd.write(fieldVarint)
    cmd.write(valueInt)

    sendCommand(cmd.toByteArray())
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

    // Start with SLIP_END
    encoded.write(SLIP_END)

    // Encode data with escaping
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

    // End with SLIP_END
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
// Communication Methods
// ========================================

def sendCommand(byte[] command) {
    try {
        byte[] encoded = slipEncode(command)

        if (logEnable) {
            logDebug "Sending: ${bytesToHex(command)}"
        }

        interfaces.rawSocket.sendMessage(hubitat.helper.HexUtils.byteArrayToHexString(encoded))
    } catch (Exception e) {
        log.error "Send command failed: ${e.message}"
        // Try to reconnect
        runIn(5, connect)
    }
}

def parse(String message) {
    try {
        byte[] data = hubitat.helper.HexUtils.hexStringToByteArray(message)

        if (logEnable) {
            logDebug "Received ${data.length} bytes"
        }

        // Decode SLIP framing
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

        // Extract all relevant fields
        Integer fanPower = findProtobufField(data, FIELD_FAN_POWER)
        Integer fanSpeed = findProtobufField(data, FIELD_FAN_SPEED)
        Integer fanDirection = findProtobufField(data, FIELD_FAN_DIRECTION)
        Integer lightPower = findProtobufField(data, FIELD_LIGHT_POWER)
        Integer lightLevel = findProtobufField(data, FIELD_LIGHT_LEVEL)
        Integer temperature = findProtobufField(data, FIELD_TEMPERATURE)

        // Extract special mode fields
        Integer whoosh = findProtobufField(data, FIELD_WHOOSH)
        Integer eco = findProtobufField(data, FIELD_ECO)
        Integer autoComfort = findProtobufField(data, FIELD_AUTO_COMFORT)
        Integer motionSense = findProtobufField(data, FIELD_MOTION_SENSE)
        Integer dimToWarm = findProtobufField(data, FIELD_DIM_TO_WARM)

        logDebug "Found fields - Power:${fanPower} Speed:${fanSpeed} Dir:${fanDirection} Light:${lightLevel} Temp:${temperature}"
        logDebug "Special modes - Whoosh:${whoosh} Eco:${eco} AutoComfort:${autoComfort} Motion:${motionSense} DimToWarm:${dimToWarm}"

        // Update fan power/switch
        if (fanPower != null) {
        String switchValue = (fanPower == 0) ? "off" : "on"
        if (device.currentValue("switch") != switchValue) {
            sendEvent(name: "switch", value: switchValue)
            logDebug "Fan power: ${switchValue}"
        }
    }

    // Update fan speed
    if (fanSpeed != null) {
        String speedName = convertSpeedToName(fanSpeed)
        if (device.currentValue("speed") != speedName) {
            sendEvent(name: "speed", value: speedName)
            logDebug "Fan speed: ${speedName} (${fanSpeed})"
        }
    }

    // Update fan direction
    if (fanDirection != null) {
        String dirName = (fanDirection == 0) ? "forward" : "reverse"
        String modeName = (fanDirection == 0) ? "Cooling (Down)" : "Heating (Up)"

        if (device.currentValue("fanDirection") != dirName) {
            sendEvent(name: "fanDirection", value: dirName)
            sendEvent(name: "fanMode", value: modeName)
            logDebug "Fan direction: ${dirName} - ${modeName}"
        }
    }

    // Update light level
    if (lightLevel != null) {
        // Convert from 0-16 to 0-100
        int percentLevel = Math.round((lightLevel as double) * 6.25) as int

        if (device.currentValue("level") != percentLevel) {
            sendEvent(name: "level", value: percentLevel)
            sendEvent(name: "lightLevel", value: lightLevel)
            logDebug "Light level: ${percentLevel}% (${lightLevel}/16)"
        }
    }

    // Update temperature
    if (temperature != null) {
        logDebug "Processing temperature: raw=${temperature}"

        // Temperature is in hundredths of degrees Celsius
        double tempC = temperature / 100.0
        double tempF = tempC * 9.0 / 5.0 + 32.0

        logDebug "Converted: ${tempC}°C = ${tempF}°F"

        // Only update if changed by more than 0.5 degrees
        Double currentTemp = device.currentValue("temperature")
        logDebug "Current temp value: ${currentTemp}"

        if (currentTemp == null || Math.abs((currentTemp as double) - tempF) > 0.5) {
            def tempRounded = Math.round(tempF * 10.0) / 10.0
            logDebug "Setting temperature to ${tempRounded}°F"
            sendEvent(name: "temperature", value: tempRounded, unit: "°F")
        } else {
            logDebug "Temperature change too small, not updating (${currentTemp} vs ${tempF})"
        }
    } else {
        logDebug "No temperature field found in response"
    }

    // Update special mode states
    if (whoosh != null) {
        String whooshState = (whoosh == 1) ? "enabled" : "disabled"
        if (device.currentValue("whooshMode") != whooshState) {
            sendEvent(name: "whooshMode", value: whooshState)
            logDebug "Whoosh mode: ${whooshState}"
        }
    }

    if (eco != null) {
        String ecoState = (eco == 1) ? "enabled" : "disabled"
        if (device.currentValue("ecoMode") != ecoState) {
            sendEvent(name: "ecoMode", value: ecoState)
            logDebug "Eco mode: ${ecoState}"
        }
    }

    if (autoComfort != null) {
        String acState = (autoComfort == 1) ? "enabled" : "disabled"
        if (device.currentValue("autoComfort") != acState) {
            sendEvent(name: "autoComfort", value: acState)
            logDebug "Auto comfort: ${acState}"
        }
    }

    if (motionSense != null) {
        String msState = (motionSense == 1) ? "enabled" : "disabled"
        if (device.currentValue("motionSense") != msState) {
            sendEvent(name: "motionSense", value: msState)
            logDebug "Motion sense: ${msState}"
        }
    }

    if (dimToWarm != null) {
        String dtwState = (dimToWarm == 1) ? "enabled" : "disabled"
        if (device.currentValue("dimToWarm") != dtwState) {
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
    int i = 0

    while (i < data.length) {
        if (i >= data.length) break

        // Parse field tag (varint)
        def tagResult = parseVarint(data, i)
        if (tagResult == null) break

        int tag = tagResult.value
        i = tagResult.nextPos

        if (tag == 0) break

        int fieldNum = tag >> 3
        int wireType = tag & 0x07

        // Wire type 0 = varint
        if (wireType == 0) {
            def valueResult = parseVarint(data, i)
            if (valueResult == null) break

            i = valueResult.nextPos

            if (fieldNum == targetField) {
                return valueResult.value
            }
        }
        // Wire type 2 = length-delimited (nested message)
        else if (wireType == 2) {
            def lengthResult = parseVarint(data, i)
            if (lengthResult == null) break

            int length = lengthResult.value
            i = lengthResult.nextPos

            if (i + length <= data.length) {
                // Recursively search nested message
                byte[] nested = data[i..<(i + length)] as byte[]
                Integer found = findProtobufField(nested, targetField)
                if (found != null) {
                    return found
                }
                i += length
            } else {
                break
            }
        }
        else {
            // Unknown wire type, stop parsing
            break
        }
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
// Socket Event Handlers
// ========================================

def socketStatus(String message) {
    logDebug "socketStatus: ${message}"

    if (message.contains("error") || message.contains("failure")) {
        log.warn "Socket error: ${message}"
        runIn(10, connect)
    }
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
