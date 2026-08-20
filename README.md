# Hide HyperOS 4 Traffic Arrows

An LSPosed module for hiding Wi-Fi and mobile-data traffic activity arrows in HyperOS 4 SystemUI.

## Requirements
- HyperOS 4
- LSPosed
- Root access
- Scope: `com.android.systemui`

## Usage
Install the APK, enable the module in LSPosed, scope it to `com.android.systemui`, then reboot or restart SystemUI.

## v1.3.2
- Reworked the traffic-arrow hook for better compatibility with different MiuiSystemUI implementations.
- Improved mobile traffic-arrow handling when switching between Wi-Fi and mobile data.
- Removed dependency on hard-coded resource IDs for the mobile-arrow fallback.
- Keeps status-bar layout dimensions and margins untouched.

## Compatibility
HyperOS SystemUI implementations can differ between devices and builds, so compatibility with every HyperOS 4 device is not guaranteed.

For issue reports, please include device model, HyperOS version/build, Android version, screenshot, and LSPosed log.

## Package
`com.zyn.hidehyperostrafficarrows`
