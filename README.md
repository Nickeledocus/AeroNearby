# AeroNearby

AeroNearby shows the nearest aircraft on a small e-ink display (StarTag MS01) and in a widget on your Android home screen. Press the button on the tag, and a few seconds later it shows the aircraft that is closest to you at that moment.

> **Made with generative AI.** The code, the design and this README were created by Claude (Anthropic), directed by the owner of this repository. The app has been tested on one phone with one MS01. The code has not been independently reviewed. Use it at your own risk.

> **Thanks to [Tag Studio](https://github.com/cowchimp/tag-studio) by cowchimp.** That project worked out how to send an image to the MS01 without the manufacturer's app. AeroNearby would not exist without that groundwork. See [Credits and sources](#credits-and-sources).

The app itself is in Dutch. This README gives the Dutch button names with a translation.

## What it shows

| | E-ink display | Widget |
|---|---|---|
| Flight number, registration and type | Yes | Yes |
| Route with progress | Yes | Yes |
| Estimated time since departure | Yes | Yes |
| Distance | Yes | Yes |
| Altitude and speed | Yes | Depends on widget size |
| Age | Yes | Depends on widget size |
| Mode S code | No | Depends on widget size |
| Picture | Silhouette, pointing in the flight direction | Photo, with the photographer's name |
| Refresh | Press the button on the tag | Every 15 minutes, with the button in the widget, and after a press on the tag |

Not every detail is known for every aircraft. The departure time is an estimate based on distance and speed.

E-ink display:
<img width="1343" height="1600" alt="E-ink_Screen" src="https://github.com/user-attachments/assets/dcba9d34-3dd7-4639-be63-c6a5809acb7f" />

Widget:
<img width="1080" height="1593" alt="Widget_Screen" src="https://github.com/user-attachments/assets/73ecbc46-777a-40fc-845b-1a743452d7ba" />

## What you need

- A phone with Android 12 or later and Bluetooth.
- For the display: a StarTag MS01 (1.54 inch, 200 x 200 pixels, black, white, yellow and red). It is [for sale on AliExpress](https://aliexpress.com/item/1005012353672132.html). This is not an affiliate link. Listings can change, so check the model and the specifications before you order.
- Pair the tag once with the manufacturer's Ink Cute app first. AeroNearby has not been tested without that step.

The widget also works without the display.

## Install

1. Download the APK from [Releases](../../releases).
2. Open the file on your phone and allow installation from this source.
3. If a Samsung phone blocks the installation, temporarily turn off Auto Blocker in "Security and privacy".

## Use

1. Tap **Test zonder display** (Test without display). Allow precise location and Bluetooth. The app shows a preview of the image.
2. Tap **Widget op startscherm zetten** (Add widget to home screen) if you want the widget.
3. Tap **Start met luisteren** (Start listening). A notification stays visible while the app listens.
4. Press the red button on the MS01 once. Keep your phone nearby.

After a successful transfer, wait a little over a minute before you press the button again. If the app stops listening while the screen is off, set its battery usage to "Unrestricted" in the Android settings.

To report a problem, tap **Logboek delen** (Share log).

## How it works

```mermaid
sequenceDiagram
    participant T as MS01
    participant A as AeroNearby
    participant W as Data sources
    T->>A: Button pressed, visible over Bluetooth
    A->>W: Request aircraft around this location
    A->>T: Connect
    W->>A: Nearest aircraft and route
    A->>A: Draw a 200 x 200 image
    A->>T: Send image
    T->>T: Refresh the screen
    T->>A: Visible again by itself after about 28 seconds
    A->>A: Ignore this
```

**Why is there a rest period?** About 28 seconds after a transfer, the MS01 becomes visible again by itself. Its broadcast is then identical to the one after a button press. The app therefore ignores the tag for 75 seconds. Without this pause, the app would keep sending images and drain the battery. As an extra safeguard, the app stops listening if the tag wakes up again after 6 attempts within 15 minutes.

| File | Purpose |
|---|---|
| `MainActivity.kt` | Screen, permissions and log |
| `TagService.kt` | Listens for the MS01 in the background |
| `PressDetector.kt` | Decides whether the button was pressed |
| `TagUploader.kt` | Bluetooth connection and transfer |
| `XteCodec.kt` | Converts the image to the MS01 protocol |
| `FlightApi.kt` | Retrieves the flight, aircraft and route |
| `FlightSource.kt` | Determines the location and prepares the image |
| `FlightImage.kt` | Draws the image for the display |
| `FlightWidget.kt` | Home screen widget |
| `Words.kt`, `AppState.kt` | Shared texts, state and log lines |

The code is in `app/src/main/java/nl/aeronearby`. The comments in the code are in Dutch.

## Build it yourself

1. Open the folder in Android Studio and wait until the Gradle sync is complete.
2. Connect your phone and click **Run**.

The APK of version 1.3 was built outside Gradle, with separate Android command-line tools. The build with Android Studio and Gradle has not been tested yet.

The signing key is deliberately not in this repository, so your own build has a different signature. Uninstall any existing copy of AeroNearby before you install your own build. To use your own key, create `keystore.properties` in the root folder:

```properties
storeFile=mykey.p12
storePassword=...
keyAlias=...
keyPassword=...
```

## Privacy

- AeroNearby has no account, no ads, no analytics and no server of its own.
- The app sends your location (accurate to about 10 meters) to adsb.fi, and to adsb.lol if adsb.fi fails, to find aircraft near you.
- The callsign is sent to adsbdb.com and sometimes to hexdb.io. The registration or Mode S code is sent to hexdb.io. Photos come from hexdb.io or Planespotters.net.
- Your last known location is stored on your phone, so that the widget can work in the background. If no location is known yet, the app searches from Utrecht, the Netherlands.
- The log stays in memory unless you share it. Note that flights and distances in the log reveal roughly where you are.

## Known limitations

- Only the StarTag MS01 is supported.
- The MS01 cannot refresh fully automatically, because you have to wake it with the button.
- The app only shows aircraft that broadcast ADS-B or a similar signal and that are picked up by a receiver. Birds do not broadcast anything. Officially.

## Credits and sources

- **[Tag Studio](https://github.com/cowchimp/tag-studio)** by cowchimp: the groundwork for the MS01. This project found the reply that the tag gives, the working sequence and packet size, and the checksums that the MS01 fails on.
- **[hass-ble-esl](https://github.com/eigger/hass-ble-esl)** by eigger (MIT License): the XTE protocol that Tag Studio and AeroNearby are based on.
- **Flight data:** [adsb.fi](https://adsb.fi) and [adsb.lol](https://adsb.lol) (Open Database License 1.0).
- **Aircraft, routes and photos:** [adsbdb.com](https://www.adsbdb.com), [hexdb.io](https://hexdb.io) and [Planespotters.net](https://www.planespotters.net). Photos remain the property of their photographers.

The data sources have their own terms. adsb.fi is for personal, non-commercial use only. Check the terms before you distribute or modify the app.

AeroNearby is an independent hobby project. It is not affiliated with StarTag, Ink Cute, Tag Studio, Anthropic or any of the data sources.

## License

No license has been chosen yet for AeroNearby's own code. The licenses of third-party components are in [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt).
