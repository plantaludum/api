package org.plantaludum.base.server.seeder

import org.springframework.jdbc.core.JdbcTemplate

/** One accepted species of the mini referential the seeder tests run against. */
internal data class SeedSpecies(val id: String, val canonical: String, val frenchName: String? = null)

/**
 * The species the demo and editorial seeders reference, as `./ingest coldp` would have stored
 * them. The seeders resolve them by canonical name and refuse to run without them. Hepatica
 * nobilis has no French name, like in the Catalogue of Life archive.
 */
internal val SEED_SPECIES: List<SeedSpecies> = listOf(
    SeedSpecies("DM1", "Bellis perennis"),
    SeedSpecies("DM2", "Papaver rhoeas"),
    SeedSpecies("DM3", "Taraxacum officinale"),
    SeedSpecies("DM4", "Trifolium repens"),
    SeedSpecies("DM5", "Bellis sylvestris"),
    SeedSpecies("DM6", "Ranunculus acris"),
    SeedSpecies("DM7", "Achillea millefolium"),
    SeedSpecies("DM8", "Plantago lanceolata"),
    SeedSpecies("DM9", "Urtica dioica"),
    SeedSpecies("DM10", "Cirsium arvense"),
    SeedSpecies("DM11", "Centaurea jacea"),
    SeedSpecies("DM12", "Leucanthemum vulgare"),
    SeedSpecies("DM13", "Malva sylvestris"),
    SeedSpecies("DM14", "Geranium robertianum"),
    SeedSpecies("DM15", "Lamium purpureum"),
    SeedSpecies("DM16", "Veronica persica"),
    SeedSpecies("DM17", "Prunella vulgaris"),
    SeedSpecies("DM18", "Hypericum perforatum"),
    SeedSpecies("DM19", "Symphytum officinale"),
    SeedSpecies("DM20", "Cichorium intybus"),
    SeedSpecies("DM21", "Daucus carota"),
    SeedSpecies("DM22", "Silene dioica"),
    SeedSpecies("DM23", "Stellaria media"),
    SeedSpecies("DM24", "Galium aparine"),
    SeedSpecies("DM25", "Rumex acetosa"),
    SeedSpecies("DM26", "Convolvulus arvensis"),
    SeedSpecies("DM27", "Vicia sepium"),
    SeedSpecies("DM28", "Lotus corniculatus"),
    SeedSpecies("DM29", "Echium vulgare"),
    SeedSpecies("DM30", "Salvia pratensis"),
    SeedSpecies("DM31", "Digitalis purpurea"),
    SeedSpecies("DM32", "Anemone nemorosa"),
    SeedSpecies("ED1", "Hepatica nobilis"),
    SeedSpecies("ED2", "Primula veris", "Coucou"),
    SeedSpecies("ED3", "Centaurea cyanus", "Bleuet"),
    SeedSpecies("ED4", "Campanula rotundifolia", "Campanule à feuilles rondes"),
    SeedSpecies("ED5", "Myosotis sylvatica", "Myosotis des forêts"),
    SeedSpecies("ED6", "Fritillaria meleagris", "Fritillaire pintade"),
    SeedSpecies("ED7", "Hyacinthoides non-scripta", "Jacinthe des bois"),
    SeedSpecies("ED8", "Ajuga reptans", "Bugle rampante"),
)

/** Inserts [SEED_SPECIES]; a second call leaves the rows as they are. */
internal fun JdbcTemplate.insertSeedReferential() {
    SEED_SPECIES.forEach { species ->
        update(
            "insert into taxon (id, scientific_name_full, scientific_name_canonical, rank, status, kingdom, genus) " +
                "values (?, ?, ?, 'species', 'accepted', 'Plantae', ?) on conflict (id) do nothing",
            species.id, "${species.canonical} L.", species.canonical, species.canonical.substringBefore(' '),
        )
        species.frenchName?.let { name ->
            update(
                "insert into taxon_vernacular_name (taxon_id, language, name, preferred) values (?, 'fra', ?, true) on conflict do nothing",
                species.id, name,
            )
        }
    }
}
