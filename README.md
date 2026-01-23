# Big Ass Fan i6 - Hubitat Integration

Complete Hubitat driver for Big Ass Fan i6 using the protobuf protocol.

## Overview

This project provides a fully functional Hubitat driver for Big Ass Fan i6 (and similar Haiku models) that use the modern protobuf-based communication protocol over TCP.

## What Works

✅ **Fan Control**
- On/Off
- Speed control (low, medium-low, medium, medium-high, high)
- Direction control (forward/reverse)
- Heating/Cooling mode presets

✅ **Light Control**
- Brightness (0-100%)
- Converts to fan's internal 0-16 scale

✅ **Temperature Monitoring**
- Built-in temperature sensor
- Auto-updates every 60 seconds
- Displays in Fahrenheit

✅ **Status Monitoring**
- Current fan state
- Current speed
- Current direction
- Current light level
- Filter usage tracking

## Installation

### 1. Install the Driver

1. In Hubitat, go to **Drivers Code** → **New Driver**
2. Copy contents from `BigAssFan_i6_Driver_v2.groovy`
3. Click **Save**

### 2. Create Device

1. Go to **Devices** → **Add Device** → **Virtual**
2. Set **Type** to "Big Ass Fan i6"
3. Give it a name (e.g., "Living Room Fan")
4. Set **Device Network Id** to something unique (e.g., "bigassfan-livingroom")
5. Click **Save Device**

### 3. Configure Device

1. On the device page, go to **Preferences**
2. Set **Fan IP Address**: Your fan's IP (e.g., `192.168.1.150`)
3. Set **Fan Port**: `31415` (default)
4. Set **Poll Interval**: `60` seconds (recommended)
5. Enable **Debug Logging** if troubleshooting
6. Click **Save Preferences**

## Usage

### Basic Commands

| Command | Description |
|---------|-------------|
| **On/Off** | Turn fan on or off |
| **Set Speed** | Select from: low, medium-low, medium, medium-high, high |
| **Set Level** | Set light brightness (0-100%) |
| **Refresh** | Update all states and temperature |
| **Reverse Fan** | Toggle between forward and reverse |

### Special Modes

| Mode | Commands | Description |
|------|----------|-------------|
| **Whoosh** | Enable/Disable Whoosh | Varies fan speed to mimic natural breezes for enhanced comfort |
| **Eco** | Enable/Disable Eco | Energy-saving mode optimizes power consumption |
| **Auto Comfort** | Enable/Disable Auto Comfort | Fan automatically adjusts based on temperature and comfort settings |
| **Motion Sense** | Enable/Disable Motion Sense | Fan responds to room occupancy (requires compatible sensor) |
| **Dim to Warm** | Enable/Disable Dim to Warm | Light gets warmer in color as you dim (i6 feature only) |

### Seasonal Modes

#### Cooling Mode (Summer)
```
Command: Set Cooling Mode
- Direction: Forward (clockwise)
- Effect: Pushes air DOWN for cooling breeze
- Recommended Speed: Medium to High
```

#### Heating Mode (Winter)
```
Command: Set Heating Mode
- Direction: Reverse (counterclockwise)
- Effect: Pulls air UP, redistributes warm air from ceiling
- Recommended Speed: LOW (avoid cold drafts)
- Perfect for: High ceilings, lofted spaces, reducing heating costs
```

### Special Modes Explained

#### Whoosh Mode
```
Commands: Enable Whoosh / Disable Whoosh
- Effect: Fan speed varies silently around current setting
- Mimics: Natural outdoor breezes
- Benefits: More comfortable than constant speed
- Best with: Medium speeds for subtle variation
```

#### Eco Mode
```
Commands: Enable Eco / Disable Eco
- Effect: Optimizes power consumption
- Benefits: Reduces energy usage while maintaining comfort
- Compatibility: Primarily for Haiku models
```

#### Auto Comfort Mode
```
Commands: Enable Auto Comfort / Disable Auto Comfort
- Effect: Fan adjusts automatically based on temperature sensor
- Benefits: Set it and forget it operation
- Works with: Built-in temperature sensor
- Note: Fan will increase speed when room gets warmer
```

#### Motion Sense Mode
```
Commands: Enable Motion Sense / Disable Motion Sense
- Effect: Fan turns on/off based on room occupancy
- Benefits: Energy savings when room is unoccupied
- Requires: Compatible motion sensor hardware
```

#### Dim to Warm Mode (i6 Only)
```
Commands: Enable Dim to Warm / Disable Dim to Warm
- Effect: Light color temperature warms as you dim
- Mimics: Traditional incandescent bulb behavior
- Benefits: More natural dimming experience
- Compatibility: i6 models only
```

### Dashboard Setup

#### Recommended Tiles

1. **Fan Control Tile**
   - Template: "Fan Control"
   - Shows: On/Off, Speed selector

2. **Temperature Tile**
   - Template: "Temperature"
   - Shows: Current room temperature from fan sensor

3. **Light Control Tile**
   - Template: "Dimmer"
   - Shows: Light brightness slider

4. **Heating Mode Button**
   - Template: "Button"
   - Command: "Set Heating Mode"

5. **Cooling Mode Button**
   - Template: "Button"
   - Command: "Set Cooling Mode"

6. **Whoosh Mode Toggle**
   - Template: "Button" or "Attribute"
   - Commands: "Enable Whoosh" / "Disable Whoosh"
   - Attribute: "whooshMode"

7. **Eco Mode Toggle**
   - Template: "Button" or "Attribute"
   - Commands: "Enable Eco" / "Disable Eco"
   - Attribute: "ecoMode"

8. **Auto Comfort Toggle**
   - Template: "Button" or "Attribute"
   - Commands: "Enable Auto Comfort" / "Disable Auto Comfort"
   - Attribute: "autoComfort"

## Technical Details

### Protocol Information

- **Connection**: TCP on port 31415
- **Encoding**: Protocol Buffers (protobuf) with SLIP framing
- **SLIP Framing**: Start/end byte `0xc0` with escape sequences
- **Commands**: Binary protobuf messages (not text)

### Protobuf Field Mapping

| Field # | Attribute | Description |
|---------|-----------|-------------|
| 43 | Fan Power | 0=off, 1=on, 2=auto |
| 44 | Fan Direction | 0=forward, 1=reverse |
| 46 | Fan Speed | 1-7 |
| 47 | Auto Comfort | boolean - auto comfort mode |
| 52 | Motion Sense | boolean - motion sensing |
| 54 | Return to Auto | boolean - return to auto after manual |
| 58 | Whoosh | boolean - whoosh mode |
| 65 | Eco | boolean - eco mode |
| 68 | Light Power | 0=off, 1=on, 2=auto |
| 69 | Light Level | 0-16 (converted to 0-100%) |
| 74 | Light Return to Auto | boolean - light auto return |
| 77 | Dim to Warm | boolean - dim to warm (i6 only) |
| 86 | Temperature | Celsius × 100 |

### Command Examples (Hex)

```
Get capabilities: 12 04 1a 02 08 06
Keep-alive probe: 12 04 1a 02 08 03
Fan power ON:     12 07 12 05 1a 03 d8 02 01
Fan power OFF:    12 07 12 05 1a 03 d8 02 00
Fan speed (N):    12 07 12 05 1a 03 f0 02 [N]  (N = 0-7)
Fan direction:    12 07 12 05 1a 03 e0 02 [0|1]  (0=fwd, 1=rev)
Light level (N):  12 07 12 05 1a 03 a8 04 [N]  (N = 0-16)

Special Modes:
Whoosh ON:        12 07 12 05 1a 03 d0 03 01
Whoosh OFF:       12 07 12 05 1a 03 d0 03 00
Eco ON:           12 07 12 05 1a 03 88 04 01
Eco OFF:          12 07 12 05 1a 03 88 04 00
Auto Comfort ON:  12 07 12 05 1a 03 f8 02 01
Auto Comfort OFF: 12 07 12 05 1a 03 f8 02 00
Motion Sense ON:  12 07 12 05 1a 03 a0 03 01
Motion Sense OFF: 12 07 12 05 1a 03 a0 03 00
Dim to Warm ON:   12 07 12 05 1a 03 a8 04 01
Dim to Warm OFF:  12 07 12 05 1a 03 a8 04 00
```

## Troubleshooting

### Fan Not Connecting

1. **Verify IP address** - Check fan's IP in Big Ass Fans mobile app
2. **Check network** - Ensure Hubitat and fan are on same network or routable
3. **Verify port 31415** - Use `nmap -p 31415 [FAN_IP]` to check if open
4. **Check logs** - Enable debug logging and look for connection errors

### Temperature Not Showing

1. Click **Refresh** button
2. Wait 60 seconds for auto-poll
3. Check logs for "Processing temperature" messages
4. Verify Field 86 is being found in responses

### Commands Not Working

1. Check **Current States** to see if fan is responding
2. Enable **Debug Logging** in preferences
3. Click a command and check logs for "Sending:" and "Received:" messages
4. Verify fan responds to Big Ass Fans mobile app (confirms fan is operational)

### VPN/Remote Access Issues

- UDP broadcast discovery doesn't work through VPN
- TCP direct connection works fine through VPN
- Must know fan's IP address (can't auto-discover)

## Energy Savings Tips

### Winter (Heating Mode)
- Set to **Reverse** (Heating Mode)
- Use **LOW** speed
- Run 24/7
- Redistributes warm air from ceiling without creating drafts
- Can reduce heating costs by 10-15% in high-ceiling spaces

### Summer (Cooling Mode)
- Set to **Forward** (Cooling Mode)
- Use **Medium to High** speed
- Creates cooling breeze
- Makes room feel 4-8°F cooler without changing thermostat

## Files in This Repository

| File | Description |
|------|-------------|
| `BigAssFan_i6_Driver_v2.groovy` | ✅ **Working Hubitat driver** - Install this! |
| `README.md` | This documentation file |
| `fan_protobuf.py` | Python test script for protocol testing |
| `fan_temp_correct.py` | Python temperature sensor reader |
| `fan_info.py` | Python script to query fan information |
| `find_fan.py` | Python UDP broadcast discovery script |

## Protocol History

### Old Protocol (Doesn't Work)
- Uses **UDP** on port 31415
- Text-based commands: `<ALL;FAN;PWR;SET;ON>`
- Found in: [sean9keenan/BigAssFansAPI](https://github.com/sean9keenan/BigAssFansAPI)
- Works with: Older SenseME fans

### New Protocol (This Driver)
- Uses **TCP** on port 31415
- Binary protobuf + SLIP framing
- Found in: [oogje/homebridge-i6-bigAssFans](https://github.com/oogje/homebridge-i6-bigAssFans)
- Works with: i6, e6, Haiku models with firmware 3.x+

## Device Information

### Confirmed Working Models
- Big Ass Fan i6
- Haiku series (3.x firmware)

### Your Fan Details (Example)
```
Model: Big Ass Fan i6
Hardware: 1050-46/64-50
Firmware: 3.3.1 / 3.2.6
MAC: e8:31:cd:59:2a:58
Protocol: Protobuf over TCP
Temperature Sensor: Yes ✓
```

## Automation Ideas

### Temperature-Based Control
```groovy
IF temperature > 75°F
THEN Set Cooling Mode
AND Set Speed to High

IF temperature < 68°F
THEN Set Heating Mode
AND Set Speed to Low
```

### Time-Based Seasonal
```groovy
// Winter Morning
IF time is 6:00 AM
THEN Set Heating Mode
AND Set Speed to Low
AND Turn On

// Summer Evening
IF time is 6:00 PM AND temperature > 72°F
THEN Set Cooling Mode
AND Set Speed to Medium-High
```

### Occupancy-Based
```groovy
IF motion detected in room
THEN Turn Fan On

IF no motion for 30 minutes
THEN Turn Fan Off
```

### Special Mode Automations
```groovy
// Whoosh mode for natural comfort
IF temperature > 72°F AND fan is on
THEN Enable Whoosh

// Eco mode overnight
IF time is 10:00 PM
THEN Enable Eco Mode

// Auto comfort during day
IF time is 7:00 AM
THEN Enable Auto Comfort
AND Set Cooling Mode

// Dim to warm for evening ambiance
IF time is 8:00 PM
THEN Enable Dim to Warm
AND Set Level to 30%
```

## Credits

**Protocol Reverse Engineering:**
- [oogje/homebridge-i6-bigAssFans](https://github.com/oogje/homebridge-i6-bigAssFans) - Protobuf protocol documentation
- [sean9keenan/BigAssFansAPI](https://github.com/sean9keenan/BigAssFansAPI) - Original UDP protocol

**Development:**
- Driver created through protocol analysis and testing
- Python scripts used for protocol discovery
- Tested on Big Ass Fan i6 with firmware 3.3.1

## License

Apache License 2.0

## Support

For issues or questions:
1. Check **Troubleshooting** section above
2. Enable **Debug Logging** and check logs
3. Verify fan works with official Big Ass Fans mobile app
4. Check that TCP port 31415 is accessible

## Version History

### v3.0 (Current)
- ✅ Special mode support: Whoosh, Eco, Auto Comfort, Motion Sense, Dim to Warm
- ✅ Advanced protobuf field encoding/decoding
- ✅ All mode states displayed in Current States
- ✅ Complete control of all i6 fan features

### v2.0
- ✅ Complete protobuf protocol implementation
- ✅ Fan control (on/off, speed, direction)
- ✅ Light control (0-100%)
- ✅ Temperature sensor support
- ✅ Heating/Cooling mode presets
- ✅ Auto-polling every 60 seconds
- ✅ Full state parsing from responses
- ✅ SLIP framing encode/decode

### v1.0 (Initial)
- Basic connection and command sending
- Limited response parsing

---

**Enjoy your Big Ass Fan integration!** 🌬️
