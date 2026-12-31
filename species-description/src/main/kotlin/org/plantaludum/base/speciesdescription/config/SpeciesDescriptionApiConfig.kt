package org.plantaludum.base.speciesdescription.config

import org.plantaludum.base.speciesdescription.adapter.out.botascopia.DataExportReader
import org.plantaludum.base.speciesdescription.adapter.out.botascopia.NameMappingReader
import org.plantaludum.base.speciesdescription.adapter.out.botascopia.SchemaFileReader
import org.plantaludum.base.speciesdescription.adapter.out.module.TaxonLookupAdapter
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionBulkLoader
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionSchemaStoreAdapter
import org.plantaludum.base.speciesdescription.adapter.out.persistence.DescriptionValueStoreAdapter
import org.plantaludum.base.speciesdescription.application.port.`in`.GetDescriptionSchemaQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.GetTaxonDescriptionQuery
import org.plantaludum.base.speciesdescription.application.port.`in`.ImportDescriptionDataCommand
import org.plantaludum.base.speciesdescription.application.port.`in`.LoadDescriptionSchemaCommand
import org.plantaludum.base.speciesdescription.application.port.`in`.SpeciesDescriptionImportApi
import org.plantaludum.base.speciesdescription.application.port.`in`.SpeciesDescriptionReadApi
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionBulkLoadPort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionSchemaStorePort
import org.plantaludum.base.speciesdescription.application.port.out.DescriptionValueStorePort
import org.plantaludum.base.speciesdescription.application.port.out.TaxonLookupPort
import org.plantaludum.base.speciesdescription.application.service.CurrentDescriptionSchema
import org.plantaludum.base.speciesdescription.application.workflows.GetDescriptionSchemaUseCase
import org.plantaludum.base.speciesdescription.application.workflows.GetTaxonDescriptionUseCase
import org.plantaludum.base.speciesdescription.application.workflows.ImportDescriptionDataUseCase
import org.plantaludum.base.speciesdescription.application.workflows.LoadDescriptionSchemaUseCase
import org.plantaludum.common.context.ModuleApiRegistration
import org.plantaludum.common.context.ModuleApiRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import javax.sql.DataSource

@Configuration
class SpeciesDescriptionApiConfig {

    @Bean
    internal fun descriptionSchemaStore(
        jdbc: NamedParameterJdbcTemplate,
        transactionManager: PlatformTransactionManager,
    ): DescriptionSchemaStorePort = DescriptionSchemaStoreAdapter(jdbc, transactionManager)

    @Bean
    internal fun descriptionValueStore(jdbc: NamedParameterJdbcTemplate): DescriptionValueStorePort =
        DescriptionValueStoreAdapter(jdbc)

    @Bean
    internal fun descriptionBulkLoader(dataSource: DataSource): DescriptionBulkLoadPort = DescriptionBulkLoader(dataSource)

    @Bean
    internal fun descriptionTaxonLookup(): TaxonLookupPort = TaxonLookupAdapter()

    @Bean
    internal fun currentDescriptionSchema(store: DescriptionSchemaStorePort): CurrentDescriptionSchema =
        CurrentDescriptionSchema(store)

    @Bean
    internal fun speciesDescriptionImportApiRegistration(
        schemaStore: DescriptionSchemaStorePort,
        valueStore: DescriptionValueStorePort,
        bulkLoad: DescriptionBulkLoadPort,
        taxonLookup: TaxonLookupPort,
        currentSchema: CurrentDescriptionSchema,
    ): ModuleApiRegistration<SpeciesDescriptionImportApi> {
        val loadSchema = LoadDescriptionSchemaUseCase(SchemaFileReader(), schemaStore, valueStore)
        val importData = ImportDescriptionDataUseCase(DataExportReader(), NameMappingReader(), taxonLookup, currentSchema, bulkLoad)

        return ModuleApiRegistry.register(SpeciesDescriptionImportApi::class, object : SpeciesDescriptionImportApi {
            override suspend fun loadSchema(command: LoadDescriptionSchemaCommand) = loadSchema.execute(command)
            override suspend fun importData(command: ImportDescriptionDataCommand) = importData.execute(command)
        })
    }

    @Bean
    internal fun speciesDescriptionReadApiRegistration(
        valueStore: DescriptionValueStorePort,
        taxonLookup: TaxonLookupPort,
        currentSchema: CurrentDescriptionSchema,
    ): ModuleApiRegistration<SpeciesDescriptionReadApi> {
        val getDescription = GetTaxonDescriptionUseCase(taxonLookup, currentSchema, valueStore)
        val getSchema = GetDescriptionSchemaUseCase(currentSchema)

        return ModuleApiRegistry.register(SpeciesDescriptionReadApi::class, object : SpeciesDescriptionReadApi {
            override suspend fun getTaxonDescription(query: GetTaxonDescriptionQuery) = getDescription.execute(query)
            override suspend fun getDescriptionSchema(query: GetDescriptionSchemaQuery) = getSchema.execute(query)
        })
    }

    /**
     * The beans handed to the callers are the ones the registry hands out, so that each call is
     * measured as a use case. The parameter only orders the beans.
     */
    @Bean
    @Suppress("UNUSED_PARAMETER")
    fun speciesDescriptionImportApi(registration: ModuleApiRegistration<SpeciesDescriptionImportApi>): SpeciesDescriptionImportApi =
        ModuleApiRegistry.require(SpeciesDescriptionImportApi::class)

    @Bean
    @Suppress("UNUSED_PARAMETER")
    fun speciesDescriptionReadApi(registration: ModuleApiRegistration<SpeciesDescriptionReadApi>): SpeciesDescriptionReadApi =
        ModuleApiRegistry.require(SpeciesDescriptionReadApi::class)
}
