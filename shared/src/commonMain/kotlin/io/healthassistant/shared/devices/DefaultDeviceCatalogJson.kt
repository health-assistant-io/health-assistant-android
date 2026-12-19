// Generated from core/backend/app/extensions/catalog/devices.json — DO NOT EDIT.
// Regenerate with: python3 scripts/sync-device-catalog.py
package io.healthassistant.shared.devices

val defaultDeviceCatalogJson: String =
    """{
  "devices": [
    {
      "aliases": [
        "Apple Watch Series",
        "Apple Watch Ultra",
        "Apple Watch SE"
      ],
      "availability": "available",
      "category": "wearables",
      "id": "apple-watch",
      "model": "Apple Watch",
      "notes": "No Android route: Apple Watch pairs only with iPhone. HealthKit is planned with the future iOS app; Apple Health export import is planned. Apple exposes no public server-side Health API.",
      "routes": [
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        },
        {
          "kind": "apple_export",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "apple"
    },
    {
      "aliases": [
        "Galaxy Watch",
        "Galaxy Watch Ultra"
      ],
      "availability": "available",
      "category": "wearables",
      "companionApps": {
        "android": {
          "packageId": "com.sec.android.app.shealth",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.sec.android.app.shealth"
        }
      },
      "id": "galaxy-watch",
      "model": "Samsung Galaxy Watch",
      "notes": "Health Connect relay via Samsung Health. Galaxy Watch does not pair with iOS. No direct Samsung cloud connector in this release.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        }
      ],
      "vendor": "samsung"
    },
    {
      "aliases": [
        "Forerunner",
        "Venu",
        "Fenix",
        "Instinct"
      ],
      "availability": "available",
      "category": "wearables",
      "companionApps": {
        "android": {
          "packageId": "com.garmin.android.apps.connectmobile",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.garmin.android.apps.connectmobile"
        }
      },
      "id": "garmin-watch",
      "model": "Garmin Forerunner / Venu / Fenix",
      "notes": "Health Connect relay via Garmin Connect. Garmin Connect writes to Apple Health on iOS (HealthKit route planned with the future iOS app). No direct Garmin cloud connector in this release.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "garmin"
    },
    {
      "aliases": [
        "Pixel Watch"
      ],
      "availability": "available",
      "category": "wearables",
      "id": "pixel-watch",
      "model": "Google Pixel Watch",
      "notes": "Health Connect relay via the Fitbit/Google Health companion app; the companion app package may change with the Fitbit-to-Google Health transition (re-check at release). Google Health API v4 cloud connector planned; the Fitbit Web API was reported retired — verify.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "integrationId": "google-health",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "google-health",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "google"
    },
    {
      "aliases": [
        "Fitbit Charge",
        "Fitbit Versa",
        "Fitbit Sense",
        "Fitbit Inspire"
      ],
      "availability": "available",
      "category": "wearables",
      "companionApps": {
        "android": {
          "packageId": "com.fitbit.FitbitMobile",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.fitbit.FitbitMobile"
        }
      },
      "id": "fitbit-tracker",
      "model": "Fitbit Charge / Versa / Sense / Inspire",
      "notes": "Health Connect relay via the Fitbit mobile app. Fitbit Web API reported retired 2026-09-30 — verify; Google Health API v4 is the successor and its cloud connector is planned only.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        },
        {
          "integrationId": "google-health",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "google-health",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "fitbit"
    },
    {
      "aliases": [
        "Huawei Watch GT",
        "Huawei Watch Fit"
      ],
      "availability": "available",
      "category": "wearables",
      "id": "huawei-watch",
      "model": "Huawei Watch",
      "notes": "Verify before shipping: Huawei Health to Health Connect write support is unclear. Gadgetbridge fallback requires verifying supported models and export path. No direct Huawei cloud connector.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "gadgetbridge",
          "platform": "android",
          "status": "planned"
        }
      ],
      "vendor": "huawei"
    },
    {
      "aliases": [
        "Polar Vantage",
        "Polar Grit X",
        "Polar Ignite"
      ],
      "availability": "available",
      "category": "wearables",
      "companionApps": {
        "android": {
          "packageId": "com.polar.androidpolarflow",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.polar.androidpolarflow"
        }
      },
      "id": "polar-watch",
      "model": "Polar Vantage / Grit / Ignite",
      "notes": "Health Connect relay via Polar Flow. Polar Flow writes to Apple Health on iOS (HealthKit route planned). No direct Polar cloud connector in this release.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "polar"
    },
    {
      "aliases": [
        "ScanWatch",
        "ScanWatch 2",
        "ScanWatch Light"
      ],
      "availability": "available",
      "category": "wearables",
      "companionApps": {
        "android": {
          "packageId": "com.withings.wiscale2",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.withings.wiscale2"
        }
      },
      "id": "withings-scanwatch",
      "model": "Withings ScanWatch",
      "notes": "Withings cloud connector is supported for mapped measure categories (heart rate, SpO2, temperature, weight, blood pressure); sleep and activity series are not wired yet. Health Connect relay via the Withings app.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "supported"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "supported"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "Oura Ring Gen3",
        "Oura Ring 4"
      ],
      "availability": "available",
      "category": "rings_bands",
      "companionApps": {
        "android": {
          "packageId": "com.ouraring.oura",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.ouraring.oura"
        }
      },
      "id": "oura-ring",
      "model": "Oura Ring",
      "notes": "Health Connect relay via the Oura app. Direct Oura cloud connector is planned only in this release.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        },
        {
          "integrationId": "oura",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "oura",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "oura"
    },
    {
      "aliases": [
        "WHOOP 4.0",
        "WHOOP 5.0",
        "WHOOP MG"
      ],
      "availability": "available",
      "category": "rings_bands",
      "companionApps": {
        "android": {
          "packageId": "com.whoop.android",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.whoop.android"
        }
      },
      "id": "whoop-strap",
      "model": "WHOOP Strap",
      "notes": "Screenless wrist band. Health Connect relay via the WHOOP app; direct WHOOP cloud connector is planned only.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        },
        {
          "integrationId": "whoop",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "whoop",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "whoop"
    },
    {
      "aliases": [
        "Ultrahuman Ring",
        "Ring AIR"
      ],
      "availability": "available",
      "category": "rings_bands",
      "id": "ultrahuman-ring",
      "model": "Ultrahuman Ring AIR",
      "notes": "Verify before shipping: Ultrahuman app Health Connect and HealthKit write support is unverified. No direct cloud connector planned.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "ultrahuman"
    },
    {
      "aliases": [
        "Mi Band",
        "Smart Band 8",
        "Smart Band 9",
        "Smart Band 10"
      ],
      "availability": "available",
      "category": "rings_bands",
      "id": "xiaomi-smart-band",
      "model": "Xiaomi Smart Band",
      "notes": "Verify before shipping: Mi Fitness/Zepp Life Health Connect write support is unclear. Gadgetbridge fallback requires verifying supported models and export path.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "gadgetbridge",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "xiaomi"
    },
    {
      "aliases": [
        "Amazfit Bip",
        "Amazfit Band"
      ],
      "availability": "available",
      "category": "rings_bands",
      "id": "amazfit-band",
      "model": "Amazfit Band / Bip",
      "notes": "Verify before shipping: Zepp app Health Connect write support is unclear. Gadgetbridge fallback requires verifying supported models and export path.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "gadgetbridge",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "amazfit"
    },
    {
      "aliases": [
        "Huawei Band 9",
        "Huawei Band 10"
      ],
      "availability": "available",
      "category": "rings_bands",
      "id": "huawei-band",
      "model": "Huawei Band",
      "notes": "Verify before shipping: Huawei Health to Health Connect write support is unclear. Gadgetbridge fallback requires verifying supported models and export path.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "gadgetbridge",
          "platform": "android",
          "status": "planned"
        }
      ],
      "vendor": "huawei"
    },
    {
      "aliases": [
        "HEM-7600T"
      ],
      "availability": "available",
      "category": "blood_pressure",
      "companionApps": {
        "android": {
          "packageId": "com.omronhealthcare.omronconnect",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.omronhealthcare.omronconnect"
        }
      },
      "id": "omron-evolv",
      "model": "Omron Evolv",
      "notes": "Health Connect relay via Omron Connect; direct Omron cloud connector planned only.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        },
        {
          "integrationId": "omron",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "omron",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "omron"
    },
    {
      "aliases": [
        "HEM-7361T",
        "Omron 10 Series"
      ],
      "availability": "available",
      "category": "blood_pressure",
      "companionApps": {
        "android": {
          "packageId": "com.omronhealthcare.omronconnect",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.omronhealthcare.omronconnect"
        }
      },
      "id": "omron-m7",
      "model": "Omron M7 Intelli IT",
      "notes": "Health Connect relay via Omron Connect; direct Omron cloud connector planned only.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        },
        {
          "integrationId": "omron",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "omron",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "omron"
    },
    {
      "aliases": [
        "BPM Connect",
        "WPM05"
      ],
      "availability": "available",
      "category": "blood_pressure",
      "companionApps": {
        "android": {
          "packageId": "com.withings.wiscale2",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.withings.wiscale2"
        }
      },
      "id": "withings-bpm-connect",
      "model": "Withings BPM Connect",
      "notes": "Withings cloud connector maps blood-pressure and heart-rate measures. Health Connect relay via the Withings app.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "supported"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "supported"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "BPM Core"
      ],
      "availability": "available",
      "category": "blood_pressure",
      "companionApps": {
        "android": {
          "packageId": "com.withings.wiscale2",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.withings.wiscale2"
        }
      },
      "id": "withings-bpm-core",
      "model": "Withings BPM Core",
      "notes": "Withings cloud connector maps blood-pressure and heart-rate measures. BPM Core adds ECG — verify whether ECG is exposed through the measures API. Health Connect relay via the Withings app.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "supported"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "supported"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "Body+",
        "WBS05"
      ],
      "availability": "available",
      "category": "scales_body",
      "companionApps": {
        "android": {
          "packageId": "com.withings.wiscale2",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.withings.wiscale2"
        }
      },
      "id": "withings-body-plus",
      "model": "Withings Body+",
      "notes": "Withings cloud connector maps weight and body-fat measures. Health Connect relay via the Withings app.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "supported"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "supported"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "Body Comp"
      ],
      "availability": "available",
      "category": "scales_body",
      "companionApps": {
        "android": {
          "packageId": "com.withings.wiscale2",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.withings.wiscale2"
        }
      },
      "id": "withings-body-comp",
      "model": "Withings Body Comp",
      "notes": "Withings cloud connector maps weight and body-fat measures; additional body-composition metrics are not mapped yet. Health Connect relay via the Withings app.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "supported"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "supported"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "Renpho Health scale"
      ],
      "availability": "available",
      "category": "scales_body",
      "id": "renpho-scale",
      "model": "Renpho Smart Body Fat Scale",
      "notes": "Verify before shipping: Renpho Health app Health Connect write support varies by model and region. No direct cloud connector.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "renpho"
    },
    {
      "aliases": [
        "Eufy Smart Scale P2"
      ],
      "availability": "available",
      "category": "scales_body",
      "id": "eufy-scale",
      "model": "Eufy Smart Scale",
      "notes": "Verify before shipping: EufyLife app Health Connect write support varies by model and region. No direct cloud connector.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "eufy"
    },
    {
      "aliases": [
        "Tanita BC-401",
        "Tanita RD-545"
      ],
      "availability": "available",
      "category": "scales_body",
      "id": "tanita-scale",
      "model": "Tanita Body Composition Scale",
      "notes": "Verify before shipping: Tanita app Health Connect write support varies by model and region. No direct cloud connector.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "tanita"
    },
    {
      "aliases": [
        "G7"
      ],
      "availability": "available",
      "category": "cgm_glucose",
      "companionApps": {
        "android": {
          "packageId": "com.dexcom.g7",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.dexcom.g7"
        }
      },
      "id": "dexcom-g7",
      "model": "Dexcom G7",
      "notes": "Dexcom API v3 partner application in progress — cloud route planned. Health Connect relay for G7 is contested — verify before shipping.",
      "routes": [
        {
          "integrationId": "dexcom",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "dexcom",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        }
      ],
      "vendor": "dexcom"
    },
    {
      "aliases": [
        "G6"
      ],
      "availability": "available",
      "category": "cgm_glucose",
      "id": "dexcom-g6",
      "model": "Dexcom G6",
      "notes": "Dexcom API v3 partner application in progress — cloud route planned. Health Connect relay is not assumed for G6.",
      "routes": [
        {
          "integrationId": "dexcom",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "dexcom",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "dexcom"
    },
    {
      "aliases": [
        "Dexcom One+"
      ],
      "availability": "available",
      "category": "cgm_glucose",
      "id": "dexcom-one",
      "model": "Dexcom One",
      "notes": "Dexcom API v3 eligibility varies by region and model (Dexcom One) — verify before shipping; cloud route planned.",
      "routes": [
        {
          "integrationId": "dexcom",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "dexcom",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "dexcom"
    },
    {
      "aliases": [
        "Libre 2"
      ],
      "availability": "planned",
      "category": "cgm_glucose",
      "id": "freestyle-libre-2",
      "model": "FreeStyle Libre 2",
      "notes": "No public patient API; cloud route is clinic/aggregator only and no direct connector is planned. Health Connect relay is not assumed — verify in region/app. Catalog availability marked planned.",
      "routes": [
        {
          "kind": "cloud",
          "platform": "android",
          "status": "no_public_api"
        },
        {
          "kind": "cloud",
          "platform": "ios",
          "status": "no_public_api"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        }
      ],
      "vendor": "abbott"
    },
    {
      "aliases": [
        "Libre 3"
      ],
      "availability": "planned",
      "category": "cgm_glucose",
      "id": "freestyle-libre-3",
      "model": "FreeStyle Libre 3",
      "notes": "No public patient API; cloud route is clinic/aggregator only and no direct connector is planned. Health Connect relay is not assumed — verify in region/app. Catalog availability marked planned.",
      "routes": [
        {
          "kind": "cloud",
          "platform": "android",
          "status": "no_public_api"
        },
        {
          "kind": "cloud",
          "platform": "ios",
          "status": "no_public_api"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        }
      ],
      "vendor": "abbott"
    },
    {
      "aliases": [
        "Withings Thermo smart thermometer"
      ],
      "availability": "available",
      "category": "oximetry_thermometry",
      "companionApps": {
        "android": {
          "packageId": "com.withings.wiscale2",
          "storeUrl": "https://play.google.com/store/apps/details?id=com.withings.wiscale2"
        }
      },
      "id": "withings-thermo",
      "model": "Withings Thermo",
      "notes": "Withings cloud connector maps body-temperature measures (types 12 and 71). Health Connect relay via the Withings app.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "supported"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "supported"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "via_relay"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "BeamO"
      ],
      "availability": "planned",
      "category": "oximetry_thermometry",
      "id": "withings-beamo",
      "model": "Withings BeamO",
      "notes": "Withings BeamO availability and measure exposure through the Withings API are unverified — verify before listing as available; cloud route planned.",
      "routes": [
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "android",
          "status": "planned"
        },
        {
          "integrationId": "withings",
          "kind": "cloud",
          "platform": "ios",
          "status": "planned"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "withings"
    },
    {
      "aliases": [
        "MightySat Rx",
        "MightySat Medical"
      ],
      "availability": "available",
      "category": "oximetry_thermometry",
      "id": "masimo-mightysat",
      "model": "Masimo MightySat",
      "notes": "No public patient API for Masimo MightySat; Health Connect relay via the Masimo app is unverified — verify before shipping.",
      "routes": [
        {
          "kind": "cloud",
          "platform": "android",
          "status": "no_public_api"
        },
        {
          "kind": "cloud",
          "platform": "ios",
          "status": "no_public_api"
        },
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        }
      ],
      "vendor": "masimo"
    },
    {
      "aliases": [
        "O2Ring",
        "Wellue SleepU"
      ],
      "availability": "available",
      "category": "oximetry_thermometry",
      "id": "wellue-o2ring",
      "model": "Wellue O2Ring",
      "notes": "Verify before shipping: Wellue app Health Connect and HealthKit write support is unverified; no public cloud API is assumed.",
      "routes": [
        {
          "kind": "health_connect",
          "platform": "android",
          "status": "planned"
        },
        {
          "kind": "healthkit",
          "platform": "ios",
          "status": "planned"
        }
      ],
      "vendor": "wellue"
    }
  ],
  "schemaVersion": 1,
  "updated": "2026-12-19"
}"""
