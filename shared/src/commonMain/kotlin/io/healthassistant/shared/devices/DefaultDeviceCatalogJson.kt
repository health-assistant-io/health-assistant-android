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
