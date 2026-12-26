package com.dautovri.bitecurve.core

// Port of Sources/BiteCore/Profiles.swift.

data class ThermalParameters(val optimum: Double, val sigmaLow: Double, val criticalMax: Double)

enum class WaterType(val raw: String) {
    WARM_FRESHWATER("warmFreshwater"), COLD_FRESHWATER("coldFreshwater"),
    INSHORE_SALT("inshoreSalt"), OFFSHORE("offshore");

    val isSalt: Boolean get() = this == INSHORE_SALT || this == OFFSHORE

    /**
     * Salt water whose level follows the moon. In the Black Sea, the Baltic and a few others the
     * tide is too small to matter, so nothing about tides is scored or shown.
     */
    fun hasTide(latitude: Double, longitude: Double): Boolean = isSalt && !FishRanges.isTideless(latitude, longitude)

    companion object {
        fun fromRaw(raw: String?): WaterType? = entries.firstOrNull { it.raw == raw }
    }
}

/** Where a species lives, by broad region, for the fish guide. What a spot offers comes from its coordinates (`Species.livesAt`). */
enum class FishRegion(val raw: String) {
    NORTH_AMERICA("northAmerica"), EUROPE("europe"), AUSTRALIA("australia"),
    ASIA("asia"), AFRICA("africa"), SOUTH_AMERICA("southAmerica");

    companion object {
        /** The region of a country code (ISO 3166-1 alpha-2). */
        fun fromRegionCode(regionCode: String?): FishRegion? {
            val code = regionCode?.uppercase() ?: return null
            return when {
                code in Species.northAmericanRegions -> NORTH_AMERICA
                code == "AU" -> AUSTRALIA
                code in Species.europeanRegions -> EUROPE
                code in Species.asianRegions -> ASIA
                code in Species.africanRegions -> AFRICA
                code in Species.southAmericanRegions -> SOUTH_AMERICA
                else -> null
            }
        }
    }
}

/** Whether a species is native to a region or was brought there. */
enum class Origin { NATIVE, INTRODUCED }

/**
 * Species thermal curves are heuristic, the same table as the Swift engine; generated from
 * tools/fishguide/catalog.tsv. `raw` is the value stored on each spot and sent in shared trips,
 * identical to the Swift raw values: never rename one, only add. The order is the Swift
 * declaration order.
 */
enum class Species(
    val raw: String,
    val displayName: String,
    val scientificName: String,
    val thermal: ThermalParameters,
    val habitat: Habitat,
    val cyprinid: Boolean = false,
    val coldWater: Boolean = false,
    val regions: Map<FishRegion, Origin> = emptyMap(),
) {
    // BEGIN GENERATED species (tools/fishguide/build.py)
    LARGEMOUTH_BASS("largemouthBass", "Largemouth bass", "Micropterus salmoides", ThermalParameters(27.0, 8.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.INTRODUCED, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.AFRICA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    WALLEYE("walleye", "Walleye", "Sander vitreus", ThermalParameters(22.0, 7.0, 31.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    NORTHERN_PIKE("northernPike", "Northern pike", "Esox lucius", ThermalParameters(20.0, 7.0, 29.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    RAINBOW_TROUT("rainbowTrout", "Rainbow trout", "Oncorhynchus mykiss", ThermalParameters(16.0, 6.0, 25.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.INTRODUCED, FishRegion.AUSTRALIA to Origin.INTRODUCED, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.AFRICA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    CRUCIAN_CARP("crucianCarp", "Crucian carp", "Carassius carassius", ThermalParameters(24.0, 6.0, 34.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    COMMON_CARP("commonCarp", "Common carp", "Cyprinus carpio", ThermalParameters(26.0, 6.0, 35.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.INTRODUCED, FishRegion.EUROPE to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.INTRODUCED, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    EUROPEAN_PERCH("europeanPerch", "Perch", "Perca fluviatilis", ThermalParameters(19.0, 7.0, 28.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.INTRODUCED, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.INTRODUCED)),
    COMMON_BREAM("commonBream", "Bream", "Abramis brama", ThermalParameters(21.0, 6.0, 30.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    /** No particular fish: the thermal term stays neutral. The default at sea. */
    GENERAL("general", "Any fish", "", ThermalParameters(20.0, 10.0, 32.0), Habitat.ANY),
    EUROPEAN_SEA_BASS("europeanSeaBass", "Sea bass", "Dicentrarchus labrax", ThermalParameters(18.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    ATLANTIC_COD("atlanticCod", "Cod", "Gadus morhua", ThermalParameters(10.0, 5.0, 18.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE)),
    ATLANTIC_MACKEREL("atlanticMackerel", "Mackerel", "Scomber scombrus", ThermalParameters(14.0, 5.0, 22.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    SEA_TROUT("seaTrout", "Sea trout", "Salmo trutta", ThermalParameters(13.0, 6.0, 22.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    FLOUNDER("flounder", "Flounder", "Platichthys flesus", ThermalParameters(15.0, 6.0, 25.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    STRIPED_BASS("stripedBass", "Striped bass", "Morone saxatilis", ThermalParameters(18.0, 6.0, 27.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    RED_DRUM("redDrum", "Red drum", "Sciaenops ocellatus", ThermalParameters(24.0, 7.0, 33.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    SMALLMOUTH_BASS("smallmouthBass", "Smallmouth bass", "Micropterus dolomieu", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.AFRICA to Origin.INTRODUCED)),
    MUSKELLUNGE("muskellunge", "Muskellunge", "Esox masquinongy", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    YELLOW_PERCH("yellowPerch", "Yellow perch", "Perca flavescens", ThermalParameters(22.0, 7.0, 31.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    BLUEGILL("bluegill", "Bluegill", "Lepomis macrochirus", ThermalParameters(28.0, 8.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.AFRICA to Origin.INTRODUCED)),
    BLACK_CRAPPIE("blackCrappie", "Black crappie", "Pomoxis nigromaculatus", ThermalParameters(23.0, 7.0, 32.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    CHANNEL_CATFISH("channelCatfish", "Channel catfish", "Ictalurus punctatus", ThermalParameters(28.0, 8.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    BLUE_CATFISH("blueCatfish", "Blue catfish", "Ictalurus furcatus", ThermalParameters(27.0, 8.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    FLATHEAD_CATFISH("flatheadCatfish", "Flathead catfish", "Pylodictis olivaris", ThermalParameters(28.0, 8.0, 37.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    BROWN_TROUT("brownTrout", "Brown trout", "Salmo trutta", ThermalParameters(15.0, 6.0, 24.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.INTRODUCED, FishRegion.EUROPE to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.INTRODUCED, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.AFRICA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    BROOK_TROUT("brookTrout", "Brook trout", "Salvelinus fontinalis", ThermalParameters(14.0, 6.0, 23.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED, FishRegion.ASIA to Origin.INTRODUCED)),
    LAKE_TROUT("lakeTrout", "Lake trout", "Salvelinus namaycush", ThermalParameters(11.0, 5.0, 20.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    CHINOOK_SALMON("chinookSalmon", "Chinook salmon", "Oncorhynchus tshawytscha", ThermalParameters(13.0, 5.0, 23.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    COHO_SALMON("cohoSalmon", "Coho salmon", "Oncorhynchus kisutch", ThermalParameters(13.0, 5.0, 23.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    WHITE_BASS("whiteBass", "White bass", "Morone chrysops", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    ZANDER("zander", "Zander", "Sander lucioperca", ThermalParameters(23.0, 7.0, 32.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    TENCH("tench", "Tench", "Tinca tinca", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.INTRODUCED, FishRegion.ASIA to Origin.NATIVE)),
    ROACH("roach", "Roach", "Rutilus rutilus", ThermalParameters(20.0, 7.0, 30.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    RUDD("rudd", "Rudd", "Scardinius erythrophthalmus", ThermalParameters(22.0, 7.0, 31.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    CHUB("chub", "Chub", "Squalius cephalus", ThermalParameters(20.0, 7.0, 30.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    BARBEL("barbel", "Barbel", "Barbus barbus", ThermalParameters(19.0, 7.0, 28.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    IDE("ide", "Ide", "Leuciscus idus", ThermalParameters(20.0, 7.0, 29.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    ASP("asp", "Asp", "Leuciscus aspius", ThermalParameters(20.0, 7.0, 29.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    WELS_CATFISH("welsCatfish", "Wels catfish", "Silurus glanis", ThermalParameters(25.0, 8.0, 34.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    GRAYLING("grayling", "Grayling", "Thymallus thymallus", ThermalParameters(14.0, 5.0, 22.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    ATLANTIC_SALMON("atlanticSalmon", "Atlantic salmon", "Salmo salar", ThermalParameters(14.0, 5.0, 23.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE)),
    ARCTIC_CHAR("arcticChar", "Arctic char", "Salvelinus alpinus", ThermalParameters(11.0, 5.0, 20.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    BURBOT("burbot", "Burbot", "Lota lota", ThermalParameters(10.0, 5.0, 20.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    MURRAY_COD("murrayCod", "Murray cod", "Maccullochella peelii", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    GOLDEN_PERCH("goldenPerch", "Golden perch", "Macquaria ambigua", ThermalParameters(25.0, 7.0, 35.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    AUSTRALIAN_BASS("australianBass", "Australian bass", "Percalates novemaculeata", ThermalParameters(23.0, 7.0, 32.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    BARRAMUNDI("barramundi", "Barramundi", "Lates calcarifer", ThermalParameters(29.0, 7.0, 38.0), Habitat.BOTH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    POLLACK("pollack", "Pollack", "Pollachius pollachius", ThermalParameters(12.0, 5.0, 20.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    SAITHE("saithe", "Saithe", "Pollachius virens", ThermalParameters(9.0, 5.0, 18.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE)),
    PLAICE("plaice", "Plaice", "Pleuronectes platessa", ThermalParameters(12.0, 5.0, 21.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    GILTHEAD_BREAM("giltheadBream", "Gilthead bream", "Sparus aurata", ThermalParameters(22.0, 6.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    GARFISH("garfish", "Garfish", "Belone belone", ThermalParameters(17.0, 5.0, 25.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    BALLAN_WRASSE("ballanWrasse", "Ballan wrasse", "Labrus bergylta", ThermalParameters(15.0, 5.0, 23.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    WHITING("whiting", "Whiting", "Merlangius merlangus", ThermalParameters(11.0, 5.0, 19.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    SPOTTED_SEATROUT("spottedSeatrout", "Spotted seatrout", "Cynoscion nebulosus", ThermalParameters(24.0, 7.0, 33.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    SNOOK("snook", "Snook", "Centropomus undecimalis", ThermalParameters(26.0, 6.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    TARPON("tarpon", "Tarpon", "Megalops atlanticus", ThermalParameters(28.0, 6.0, 36.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE)),
    BLUEFISH("bluefish", "Bluefish", "Pomatomus saltatrix", ThermalParameters(21.0, 6.0, 29.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    SUMMER_FLOUNDER("summerFlounder", "Summer flounder", "Paralichthys dentatus", ThermalParameters(20.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    BLACK_SEA_BASS("blackSeaBass", "Black sea bass", "Centropristis striata", ThermalParameters(19.0, 6.0, 27.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    SHEEPSHEAD("sheepshead", "Sheepshead", "Archosargus probatocephalus", ThermalParameters(23.0, 7.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    RED_SNAPPER("redSnapper", "Red snapper", "Lutjanus campechanus", ThermalParameters(24.0, 6.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    KING_MACKEREL("kingMackerel", "King mackerel", "Scomberomorus cavalla", ThermalParameters(26.0, 5.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    MAHI_MAHI("mahiMahi", "Mahi-mahi", "Coryphaena hippurus", ThermalParameters(26.0, 5.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    YELLOWFIN_TUNA("yellowfinTuna", "Yellowfin tuna", "Thunnus albacares", ThermalParameters(25.0, 5.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE)),
    AUSTRALASIAN_SNAPPER("australasianSnapper", "Snapper", "Chrysophrys auratus", ThermalParameters(19.0, 6.0, 27.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    DUSKY_FLATHEAD("duskyFlathead", "Dusky flathead", "Platycephalus fuscus", ThermalParameters(22.0, 6.0, 30.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    YELLOWFIN_BREAM("yellowfinBream", "Yellowfin bream", "Acanthopagrus australis", ThermalParameters(22.0, 7.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    KING_GEORGE_WHITING("kingGeorgeWhiting", "King George whiting", "Sillaginodes punctatus", ThermalParameters(18.0, 5.0, 26.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    YELLOWTAIL_KINGFISH("yellowtailKingfish", "Yellowtail kingfish", "Seriola lalandi", ThermalParameters(21.0, 5.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    JAPANESE_SEABASS("japaneseSeabass", "Japanese sea bass", "Lateolabrax japonicus", ThermalParameters(18.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    RED_SEABREAM("redSeabream", "Red seabream", "Pagrus major", ThermalParameters(19.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    BLACK_SEABREAM("blackSeabream", "Black seabream", "Acanthopagrus schlegelii", ThermalParameters(20.0, 6.0, 30.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    LARGEHEAD_HAIRTAIL("largeheadHairtail", "Largehead hairtail", "Trichiurus lepturus", ThermalParameters(21.0, 6.0, 33.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE)),
    JAPANESE_HORSE_MACKEREL("japaneseHorseMackerel", "Japanese horse mackerel", "Trachurus japonicus", ThermalParameters(19.0, 6.0, 27.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    JAPANESE_AMBERJACK("japaneseAmberjack", "Japanese amberjack", "Seriola quinqueradiata", ThermalParameters(20.0, 5.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    JAPANESE_SPANISH_MACKEREL("japaneseSpanishMackerel", "Japanese Spanish mackerel", "Scomberomorus niphonius", ThermalParameters(18.0, 5.0, 26.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    OLIVE_FLOUNDER("oliveFlounder", "Olive flounder", "Paralichthys olivaceus", ThermalParameters(18.0, 6.0, 27.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    ORANGE_SPOTTED_GROUPER("orangeSpottedGrouper", "Orange-spotted grouper", "Epinephelus coioides", ThermalParameters(27.0, 6.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE)),
    MANGROVE_JACK("mangroveJack", "Mangrove jack", "Lutjanus argentimaculatus", ThermalParameters(28.0, 6.0, 35.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE)),
    NARROW_BARRED_MACKEREL("narrowBarredMackerel", "Narrow-barred Spanish mackerel", "Scomberomorus commerson", ThermalParameters(27.0, 5.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.EUROPE to Origin.INTRODUCED)),
    COBIA("cobia", "Cobia", "Rachycentron canadum", ThermalParameters(26.0, 6.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    GIANT_TREVALLY("giantTrevally", "Giant trevally", "Caranx ignobilis", ThermalParameters(27.0, 6.0, 33.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    TALANG_QUEENFISH("talangQueenfish", "Talang queenfish", "Scomberoides commersonnianus", ThermalParameters(28.0, 6.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE)),
    SAILFISH("sailfish", "Sailfish", "Istiophorus platypterus", ThermalParameters(27.0, 5.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE)),
    WAHOO("wahoo", "Wahoo", "Acanthocybium solandri", ThermalParameters(26.0, 5.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE)),
    SKIPJACK_TUNA("skipjackTuna", "Skipjack tuna", "Katsuwonus pelamis", ThermalParameters(25.0, 5.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE)),
    GREATER_AMBERJACK("greaterAmberjack", "Greater amberjack", "Seriola dumerili", ThermalParameters(23.0, 6.0, 30.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE)),
    BONEFISH("bonefish", "Bonefish", "Albula vulpes", ThermalParameters(27.0, 6.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    PERMIT("permit", "Permit", "Trachinotus falcatus", ThermalParameters(27.0, 6.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    GREAT_BARRACUDA("greatBarracuda", "Great barracuda", "Sphyraena barracuda", ThermalParameters(27.0, 6.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE)),
    ROOSTERFISH("roosterfish", "Roosterfish", "Nematistius pectoralis", ThermalParameters(26.0, 5.0, 32.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    CORAL_TROUT("coralTrout", "Coral trout", "Plectropomus leopardus", ThermalParameters(26.0, 5.0, 31.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    MULLOWAY("mulloway", "Mulloway", "Argyrosomus japonicus", ThermalParameters(20.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    AUSTRALIAN_SALMON("australianSalmon", "Australian salmon", "Arripis trutta", ThermalParameters(17.0, 5.0, 25.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    SILVER_TREVALLY("silverTrevally", "Silver trevally", "Pseudocaranx georgianus", ThermalParameters(18.0, 5.0, 26.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    BLACK_BREAM("blackBream", "Black bream", "Acanthopagrus butcheri", ThermalParameters(20.0, 6.0, 30.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AUSTRALIA to Origin.NATIVE)),
    GRASS_CARP("grassCarp", "Grass carp", "Ctenopharyngodon idella", ThermalParameters(25.0, 6.0, 35.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.INTRODUCED, FishRegion.EUROPE to Origin.INTRODUCED, FishRegion.AFRICA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    STRIPED_SNAKEHEAD("stripedSnakehead", "Striped snakehead", "Channa striata", ThermalParameters(28.0, 7.0, 38.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    NORTHERN_SNAKEHEAD("northernSnakehead", "Northern snakehead", "Channa argus", ThermalParameters(24.0, 8.0, 34.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.INTRODUCED)),
    GIANT_SNAKEHEAD("giantSnakehead", "Giant snakehead", "Channa micropeltes", ThermalParameters(29.0, 6.0, 37.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    GOLDEN_MAHSEER("goldenMahseer", "Golden mahseer", "Tor putitora", ThermalParameters(21.0, 6.0, 29.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    ROHU("rohu", "Rohu", "Labeo rohita", ThermalParameters(28.0, 6.0, 37.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    CATLA("catla", "Catla", "Labeo catla", ThermalParameters(28.0, 6.0, 36.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    MANDARIN_FISH("mandarinFish", "Mandarin fish", "Siniperca chuatsi", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    TAIMEN("taimen", "Taimen", "Hucho taimen", ThermalParameters(14.0, 6.0, 22.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    AMUR_PIKE("amurPike", "Amur pike", "Esox reichertii", ThermalParameters(19.0, 7.0, 28.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    LENOK("lenok", "Lenok", "Brachymystax lenok", ThermalParameters(14.0, 5.0, 22.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    AYU("ayu", "Ayu", "Plecoglossus altivelis", ThermalParameters(20.0, 5.0, 27.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    WHITE_SPOTTED_CHAR("whiteSpottedChar", "White-spotted char", "Salvelinus leucomaenis", ThermalParameters(12.0, 5.0, 20.0), Habitat.FRESH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    MASU_SALMON("masuSalmon", "Masu salmon", "Oncorhynchus masou", ThermalParameters(13.0, 5.0, 21.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    GIBEL_CARP("gibelCarp", "Gibel carp", "Carassius gibelio", ThermalParameters(23.0, 7.0, 35.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE, FishRegion.EUROPE to Origin.INTRODUCED)),
    AMUR_CATFISH("amurCatfish", "Amur catfish", "Silurus asotus", ThermalParameters(24.0, 7.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.ASIA to Origin.NATIVE)),
    CREVALLE_JACK("crevalleJack", "Crevalle jack", "Caranx hippos", ThermalParameters(27.0, 7.0, 34.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE)),
    LEERFISH("leerfish", "Leerfish", "Lichia amia", ThermalParameters(21.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    GALJOEN("galjoen", "Galjoen", "Dichistius capensis", ThermalParameters(16.0, 5.0, 22.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE)),
    WHITEMOUTH_CROAKER("whitemouthCroaker", "Whitemouth croaker", "Micropogonias furnieri", ThermalParameters(21.0, 7.0, 33.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    FINE_FLOUNDER("fineFlounder", "Fine flounder", "Paralichthys adspersus", ThermalParameters(17.0, 5.0, 24.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    CORVINA_DRUM("corvinaDrum", "Corvina", "Cilus gilberti", ThermalParameters(16.0, 5.0, 23.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    TURBOT("turbot", "Turbot", "Scophthalmus maximus", ThermalParameters(15.0, 6.0, 23.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    HORSE_MACKEREL("horseMackerel", "Horse mackerel", "Trachurus trachurus", ThermalParameters(16.0, 6.0, 25.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    MEDITERRANEAN_HORSE_MACKEREL("mediterraneanHorseMackerel", "Mediterranean horse mackerel", "Trachurus mediterraneus", ThermalParameters(20.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    RED_MULLET("redMullet", "Red mullet", "Mullus barbatus", ThermalParameters(18.0, 6.0, 26.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    GOLDEN_GREY_MULLET("goldenGreyMullet", "Golden grey mullet", "Chelon auratus", ThermalParameters(21.0, 7.0, 30.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    FLATHEAD_GREY_MULLET("flatheadGreyMullet", "Flathead grey mullet", "Mugil cephalus", ThermalParameters(24.0, 8.0, 33.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.AUSTRALIA to Origin.NATIVE)),
    ROUND_GOBY("roundGoby", "Round goby", "Neogobius melanostomus", ThermalParameters(19.0, 8.0, 31.0), Habitat.BOTH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.INTRODUCED, FishRegion.ASIA to Origin.NATIVE)),
    PONTIC_SHAD("ponticShad", "Pontic shad", "Alosa immaculata", ThermalParameters(15.0, 5.0, 23.0), Habitat.BOTH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    ATLANTIC_BONITO("atlanticBonito", "Atlantic bonito", "Sarda sarda", ThermalParameters(20.0, 5.0, 27.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    COMMON_DENTEX("commonDentex", "Common dentex", "Dentex dentex", ThermalParameters(20.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    WHITE_SEABREAM("whiteSeabream", "White seabream", "Diplodus sargus", ThermalParameters(19.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    MEAGRE("meagre", "Meagre", "Argyrosomus regius", ThermalParameters(20.0, 6.0, 28.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    HADDOCK("haddock", "Haddock", "Melanogrammus aeglefinus", ThermalParameters(8.0, 5.0, 16.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    LING("ling", "Ling", "Molva molva", ThermalParameters(9.0, 5.0, 15.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    ATLANTIC_HALIBUT("atlanticHalibut", "Atlantic halibut", "Hippoglossus hippoglossus", ThermalParameters(7.0, 4.0, 14.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    COMMON_DAB("commonDab", "Common dab", "Limanda limanda", ThermalParameters(10.0, 6.0, 20.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.EUROPE to Origin.NATIVE)),
    PACIFIC_HALIBUT("pacificHalibut", "Pacific halibut", "Hippoglossus stenolepis", ThermalParameters(7.0, 4.0, 14.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    LINGCOD("lingcod", "Lingcod", "Ophiodon elongatus", ThermalParameters(11.0, 5.0, 18.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    PINK_SALMON("pinkSalmon", "Pink salmon", "Oncorhynchus gorbuscha", ThermalParameters(12.0, 5.0, 20.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE, FishRegion.EUROPE to Origin.INTRODUCED)),
    SOCKEYE_SALMON("sockeyeSalmon", "Sockeye salmon", "Oncorhynchus nerka", ThermalParameters(12.0, 5.0, 20.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    CHUM_SALMON("chumSalmon", "Chum salmon", "Oncorhynchus keta", ThermalParameters(11.0, 5.0, 19.0), Habitat.BOTH, cyprinid = false, coldWater = true, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    CALIFORNIA_HALIBUT("californiaHalibut", "California halibut", "Paralichthys californicus", ThermalParameters(17.0, 5.0, 24.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    KELP_BASS("kelpBass", "Kelp bass", "Paralabrax clathratus", ThermalParameters(18.0, 5.0, 24.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    PACIFIC_COD("pacificCod", "Pacific cod", "Gadus macrocephalus", ThermalParameters(7.0, 5.0, 15.0), Habitat.SALT, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.NORTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.NATIVE)),
    NILE_TILAPIA("nileTilapia", "Nile tilapia", "Oreochromis niloticus", ThermalParameters(29.0, 8.0, 39.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED, FishRegion.NORTH_AMERICA to Origin.INTRODUCED)),
    NILE_PERCH("nilePerch", "Nile perch", "Lates niloticus", ThermalParameters(27.0, 6.0, 35.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE)),
    AFRICAN_TIGERFISH("africanTigerfish", "African tigerfish", "Hydrocynus vittatus", ThermalParameters(27.0, 6.0, 35.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE)),
    SHARPTOOTH_CATFISH("sharptoothCatfish", "Sharptooth catfish", "Clarias gariepinus", ThermalParameters(27.0, 8.0, 37.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED)),
    SMALLMOUTH_YELLOWFISH("smallmouthYellowfish", "Smallmouth yellowfish", "Labeobarbus aeneus", ThermalParameters(22.0, 7.0, 31.0), Habitat.FRESH, cyprinid = true, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE)),
    MOZAMBIQUE_TILAPIA("mozambiqueTilapia", "Mozambique tilapia", "Oreochromis mossambicus", ThermalParameters(28.0, 8.0, 39.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.AFRICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED, FishRegion.SOUTH_AMERICA to Origin.INTRODUCED, FishRegion.NORTH_AMERICA to Origin.INTRODUCED, FishRegion.AUSTRALIA to Origin.INTRODUCED)),
    PEACOCK_BASS("peacockBass", "Peacock bass", "Cichla ocellaris", ThermalParameters(28.0, 5.0, 35.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.INTRODUCED, FishRegion.ASIA to Origin.INTRODUCED)),
    GOLDEN_DORADO("goldenDorado", "Golden dorado", "Salminus brasiliensis", ThermalParameters(25.0, 6.0, 33.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    PACU("pacu", "Pacu", "Piaractus mesopotamicus", ThermalParameters(27.0, 6.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    RED_BELLIED_PIRANHA("redBelliedPiranha", "Red-bellied piranha", "Pygocentrus nattereri", ThermalParameters(27.0, 5.0, 35.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    SPOTTED_SORUBIM("spottedSorubim", "Spotted sorubim", "Pseudoplatystoma corruscans", ThermalParameters(26.0, 6.0, 34.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE)),
    TAMBAQUI("tambaqui", "Tambaqui", "Colossoma macropomum", ThermalParameters(28.0, 5.0, 37.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED)),
    TRAHIRA("trahira", "Trahira", "Hoplias malabaricus", ThermalParameters(26.0, 8.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.NORTH_AMERICA to Origin.NATIVE)),
    PEJERREY("pejerrey", "Pejerrey", "Odontesthes bonariensis", ThermalParameters(16.0, 7.0, 31.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED)),
    ARAPAIMA("arapaima", "Arapaima", "Arapaima gigas", ThermalParameters(29.0, 4.0, 36.0), Habitat.FRESH, cyprinid = false, coldWater = false, regions = mapOf(FishRegion.SOUTH_AMERICA to Origin.NATIVE, FishRegion.ASIA to Origin.INTRODUCED));
    // END GENERATED species

    enum class Habitat { FRESH, SALT, BOTH, ANY }

    /** Whether the species belongs on a spot with this water. */
    fun livesIn(water: WaterType): Boolean = when (habitat) {
        Habitat.ANY, Habitat.BOTH -> true
        Habitat.SALT -> water.isSalt
        Habitat.FRESH -> !water.isSalt
    }

    /**
     * Whether the species is found around this coordinate, in this water. In fresh water that is
     * the area (about 130 km), not the single lake or river.
     */
    fun livesAt(water: WaterType, latitude: Double, longitude: Double): Boolean =
        livesIn(water) && (this == GENERAL || FishRanges.lives(this, water.isSalt, latitude, longitude))

    /** Carp and their kin, for which no lunar effect is documented. */
    val isCyprinid: Boolean get() = cyprinid

    val defaultWater: WaterType
        get() = when {
            habitat == Habitat.SALT -> WaterType.INSHORE_SALT
            coldWater -> WaterType.COLD_FRESHWATER
            else -> WaterType.WARM_FRESHWATER
        }

    companion object {
        fun fromRaw(raw: String?): Species? = entries.firstOrNull { it.raw == raw }

        /** Every fish of this water anywhere, the general profile first. */
        fun choices(water: WaterType): List<Species> =
            listOf(GENERAL) + entries.filter { it != GENERAL && it.livesIn(water) }

        /** The fish a spot offers: those of its water found around it, the general profile first. */
        fun choices(water: WaterType, latitude: Double, longitude: Double): List<Species> =
            choices(water).filter { it.livesAt(water, latitude, longitude) }

        val northAmericanRegions = setOf(
            "AG", "AI", "AW", "BB", "BL", "BM", "BQ", "BS", "BZ", "CA", "CR", "CU",
            "CW", "DM", "DO", "GD", "GL", "GP", "GT", "HN", "HT", "JM", "KN", "KY",
            "LC", "MF", "MQ", "MS", "MX", "NI", "PA", "PM", "PR", "SV", "SX", "TC",
            "TT", "US", "VC", "VG", "VI",
        )

        val europeanRegions = setOf(
            "AD", "AL", "AT", "BA", "BE", "BG", "BY", "CH", "CY", "CZ", "DE", "DK", "EE", "ES", "FI", "FO",
            "FR", "GB", "GG", "GI", "GR", "HR", "HU", "IE", "IM", "IS", "IT", "JE", "LI", "LT", "LU", "LV",
            "MC", "MD", "ME", "MK", "MT", "NL", "NO", "PL", "PT", "RO", "RS", "RU", "SE", "SI", "SK", "SM",
            "UA", "VA", "XK",
        )

        val asianRegions: Set<String> = setOf(
            "AE", "AF", "AM", "AZ", "BD", "BH", "BN", "BT", "CN", "GE", "HK", "ID", "IL", "IN", "IQ", "IR",
            "JO", "JP", "KG", "KH", "KP", "KR", "KW", "KZ", "LA", "LB", "LK", "MM", "MN", "MO", "MV", "MY",
            "NP", "OM", "PH", "PK", "PS", "QA", "SA", "SG", "SY", "TH", "TJ", "TL", "TM", "TR", "TW", "UZ",
            "VN", "YE",
        )

        val africanRegions: Set<String> = setOf(
            "AO", "BF", "BI", "BJ", "BW", "CD", "CF", "CG", "CI", "CM", "CV", "DJ", "DZ", "EG", "EH", "ER",
            "ET", "GA", "GH", "GM", "GN", "GQ", "GW", "KE", "KM", "LR", "LS", "LY", "MA", "MG", "ML", "MR",
            "MU", "MW", "MZ", "NA", "NE", "NG", "RE", "RW", "SC", "SD", "SL", "SN", "SO", "SS", "ST", "SZ",
            "TD", "TG", "TN", "TZ", "UG", "YT", "ZA", "ZM", "ZW",
        )

        val southAmericanRegions: Set<String> = setOf(
            "AR", "BO", "BR", "CL", "CO", "EC", "FK", "GF", "GY", "PE", "PY", "SR", "UY", "VE",
        )

        /** The fish a new spot starts with: the general profile at sea, else by region. */
        fun defaultSpecies(regionCode: String?, water: WaterType): Species =
            if (water.isSalt) GENERAL else defaultSpecies(regionCode)

        /** The same for a spot on the map: "Any fish" where the usual fish of the country is not found. */
        fun defaultSpecies(regionCode: String?, water: WaterType, latitude: Double, longitude: Double): Species =
            defaultSpecies(regionCode, water).takeIf { it.livesAt(water, latitude, longitude) } ?: GENERAL

        /** North America: walleye; Australia: golden perch; New Zealand: brown trout; else northern pike. */
        fun defaultSpecies(regionCode: String?): Species {
            val code = regionCode?.uppercase()
            return when {
                code == "AU" -> GOLDEN_PERCH
                code == "NZ" -> BROWN_TROUT
                code != null && code in northAmericanRegions -> WALLEYE
                else -> NORTHERN_PIKE
            }
        }
    }
}

/** Prior factor weights. The ordering is evidence-informed; the numbers are heuristic. */
data class Weights(
    val light: Double, val thermal: Double, val wind: Double,
    val pressure: Double, val solunar: Double, val tide: Double,
) {
    companion object {
        fun prior(water: WaterType, species: Species? = null): Weights = when (water) {
            WaterType.WARM_FRESHWATER -> {
                // Lunar evidence exists for walleye/muskie, not for bass or carp.
                val solunar = if (species == Species.LARGEMOUTH_BASS || species?.isCyprinid == true) 0.05 else 0.10
                Weights(0.25, 0.20, 0.20, 0.15, solunar, 0.0)
            }
            // Trout: solunar tables did not predict catch rate; keep near zero.
            WaterType.COLD_FRESHWATER -> Weights(0.25, 0.25, 0.15, 0.10, 0.02, 0.0)
            WaterType.INSHORE_SALT -> Weights(0.20, 0.15, 0.10, 0.10, 0.05, 0.35)
            WaterType.OFFSHORE -> Weights(0.20, 0.25, 0.10, 0.05, 0.05, 0.10)
        }
    }
}
