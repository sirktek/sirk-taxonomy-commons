package no.sirktek.taxonomy;

import no.sirktek.taxonomy.loader.CommonRdfsTaxonomyLoader;
import no.sirktek.taxonomy.model.CategoryInfo;
import no.sirktek.taxonomy.model.EnumValue;
import no.sirktek.taxonomy.model.PropertyDefinition;
import no.sirktek.taxonomy.model.TaxonomyTree;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommonTaxonomyServiceTest {

    private CommonTaxonomyService taxonomyService;

    @BeforeEach
    void setUp() {
        taxonomyService = new CommonTaxonomyService();
    }

    @Test
    void shouldLoadBaseTaxonomy() {
        TaxonomyTree taxonomy = taxonomyService.loadBaseTaxonomy();

        assertNotNull(taxonomy);
        assertNotNull(taxonomy.rootCategories());
        assertTrue(taxonomy.rootCategories().size() >= 6,
                "Expected at least 6 root classes (Manufacturer, Model, Resource, EmissionEntry, ConsistsOfEntry, EnergySourceEntry)");
    }

    @Test
    void shouldExposeExpectedCrossCuttingClasses() {
        Set<String> classNames = taxonomyService.loadBaseTaxonomy().rootCategories().stream()
                .map(CategoryInfo::className)
                .collect(Collectors.toSet());

        assertTrue(classNames.containsAll(List.of(
                "Manufacturer",
                "Model",
                "Resource",
                "EmissionEntry",
                "ConsistsOfEntry",
                "EnergySourceEntry")),
                "Missing one or more cross-cutting classes; got " + classNames);
    }

    @Test
    void allClassUrisAreInCommonNamespace() {
        for (CategoryInfo cat : taxonomyService.loadBaseTaxonomy().rootCategories()) {
            assertTrue(cat.uri() != null && cat.uri().startsWith("http://taxonomy.sirktek.no/common#"),
                    "Unexpected namespace for " + cat.className() + ": " + cat.uri());
        }
    }

    @Test
    void departmentIsARootClassWithOnlyAMultiValuedLocationProperty() {
        CategoryInfo dept = taxonomyService.getCategoryByClassName("Department").orElseThrow();

        assertEquals("Department", dept.englishName());
        assertEquals("Avdeling", dept.norwegianName());
        assertNull(dept.parentClassName());
        assertEquals(1, dept.properties().size());
        PropertyDefinition location = dept.properties().get(0);
        assertEquals("location", location.name());
        assertEquals("Locations", location.englishLabel());
        assertEquals("Lokasjoner", location.norwegianLabel());
        assertEquals("http://taxonomy.sirktek.no/logistics#Location", location.rangeType());
        assertTrue(location.multiValued());
        assertTrue(location.enumValues().isEmpty());
    }

    @Test
    void manufacturerHasExpectedProperties() {
        Optional<CategoryInfo> manufacturer = taxonomyService.getCategoryByClassName("Manufacturer");

        assertTrue(manufacturer.isPresent());
        Set<String> propNames = manufacturer.get().properties().stream()
                .map(p -> p.name())
                .collect(Collectors.toSet());
        assertTrue(propNames.containsAll(List.of("address", "organizationNumber", "homepage")),
                "Manufacturer should declare address/organizationNumber/homepage; got " + propNames);
    }

    @Test
    void modelHasExpectedProperties() {
        Optional<CategoryInfo> model = taxonomyService.getCategoryByClassName("Model");

        assertTrue(model.isPresent());
        Set<String> propNames = model.get().properties().stream()
                .map(p -> p.name())
                .collect(Collectors.toSet());
        assertTrue(propNames.containsAll(List.of("manufacturer", "epd", "productPage")),
                "Model should declare manufacturer/epd/productPage; got " + propNames);
    }

    @Test
    void resourceHasExpectedProperties() {
        Optional<CategoryInfo> resource = taxonomyService.getCategoryByClassName("Resource");

        assertTrue(resource.isPresent());
        Set<String> propNames = resource.get().properties().stream()
                .map(p -> p.name())
                .collect(Collectors.toSet());
        assertTrue(propNames.containsAll(List.of("unit", "resourceType", "manufacturer")),
                "Resource should declare unit/resourceType/manufacturer; got " + propNames);
    }

    @Test
    void depreciationGroupEnumerationClassIsExposed() {
        CategoryInfo group = taxonomyService.getCategoryByClassName("DepreciationGroup").orElseThrow();
        assertEquals("Tax Depreciation Group", group.englishName());
        assertEquals("Saldogruppe", group.norwegianName());
        assertEquals(0, group.properties().size(),
                "DepreciationGroup is an enumeration class — its instances carry the data, not rdf:Property domains");
    }

    @Test
    void depreciationGroupInstancesCoverSaldogruppeAToJWithStatutoryRates() {
        Model model = loadCommonModel();
        String ns = "http://taxonomy.sirktek.no/common#";
        Property rate = model.createProperty(ns + "depreciationRate");
        Property jurisdiction = model.createProperty(ns + "jurisdiction");
        Property notation = model.createProperty("http://www.w3.org/2004/02/skos/core#notation");
        Resource groupClass = model.createResource(ns + "DepreciationGroup");

        // skatteloven § 14-43 (1) maximum yearly rates, percent
        Map<String, Integer> expected = Map.of(
                "a", 30, "b", 20, "c", 24, "d", 20, "e", 14,
                "f", 12, "g", 5, "h", 4, "i", 2, "j", 10);

        Map<String, Integer> actual = model.listSubjectsWithProperty(RDF.type, groupClass).toList().stream()
                .collect(Collectors.toMap(
                        r -> r.getRequiredProperty(notation).getString(),
                        r -> r.getRequiredProperty(rate).getLiteral().getValue() instanceof BigDecimal bd
                                ? bd.intValue()
                                : r.getRequiredProperty(rate).getInt()));
        assertEquals(expected, actual);

        for (Resource group : model.listSubjectsWithProperty(RDF.type, groupClass).toList()) {
            assertEquals("NO", group.getRequiredProperty(jurisdiction).getString(),
                    group.getURI() + " must be tagged as Norwegian");
            assertTrue(group.getURI().startsWith(ns + "DepreciationGroup"), group.getURI());
            assertTrue(group.listProperties(RDFS.label).toList().stream()
                    .map(st -> st.getLanguage()).collect(Collectors.toSet()).containsAll(Set.of("en", "no")),
                    group.getURI() + " needs en and no labels");
        }
    }

    @Test
    void accountingPropertiesAreDeclaredWithExpectedRangesAndPrivateSet() {
        Model model = loadCommonModel();
        String ns = "http://taxonomy.sirktek.no/common#";
        Property jurisdiction = model.createProperty(ns + "jurisdiction");
        Property privateSet = model.createProperty(ns + "privateSet");

        Resource ledgerAccount = model.getResource(ns + "ledgerAccount");
        Resource valuations = model.getResource(ns + "valuations");
        Resource depreciationGroup = model.getResource(ns + "depreciationGroup");

        assertEquals("http://www.w3.org/2001/XMLSchema#string",
                ledgerAccount.getRequiredProperty(RDFS.range).getResource().getURI());
        assertEquals(ns + "AssetValuationEntry", valuations.getRequiredProperty(RDFS.range).getResource().getURI());
        assertEquals(ns + "DepreciationGroup",
                depreciationGroup.getRequiredProperty(RDFS.range).getResource().getURI());

        for (String gone : List.of("bookValue", "taxValue", "wealthTaxValue", "AssetValueEntry")) {
            assertNull(model.getResource(ns + gone).getProperty(RDF.type), gone + " was replaced by valuations");
        }

        assertNull(depreciationGroup.getProperty(jurisdiction),
                "depreciationGroup is global; its values are tagged per jurisdiction instead");
        assertNull(model.getResource(ns + "DepreciationGroup").getProperty(jurisdiction),
                "the enumeration class is global; its instances are tagged");
        assertNull(ledgerAccount.getProperty(jurisdiction), "ledgerAccount is jurisdiction-neutral");
        assertNull(valuations.getProperty(jurisdiction), "valuations is neutral; only its wealthValue field is Norwegian");

        // No domain in commons: domains opt in via schema:domainIncludes in their own ttl.
        Property domainIncludes = model.createProperty("https://schema.org/domainIncludes");
        for (Resource p : List.of(ledgerAccount, valuations, depreciationGroup)) {
            assertEquals("accounting", p.getRequiredProperty(privateSet).getString());
            assertNull(p.getProperty(RDFS.domain), p.getURI() + " must not fix a domain in commons");
            assertNull(p.getProperty(domainIncludes), p.getURI() + " must not fix a domain in commons");
        }
    }

    @Test
    void commercialTermsAreDeclaredWithRangesLabelsAndPrivateSet() {
        Model model = loadCommonModel();
        String ns = "http://taxonomy.sirktek.no/common#";
        String xsd = "http://www.w3.org/2001/XMLSchema#";
        Property privateSet = model.createProperty(ns + "privateSet");
        Property domainIncludes = model.createProperty("https://schema.org/domainIncludes");

        record Term(String name, String range, String en, String no) { }
        for (Term t : List.of(
                new Term("marketValue", "decimal", "Market value", "Markedsverdi"),
                new Term("marketValueDate", "date", "Valuation date", "Verdsettelsesdato"),
                new Term("monthlyRentExVAT", "decimal", "Monthly rent (excl. VAT)", "Månedsleie (eks. mva)"),
                new Term("monthlyServiceChargeExVAT", "decimal", "Monthly service charge (excl. VAT)",
                        "Felleskostnader per måned (eks. mva)"))) {
            Resource p = model.getResource(ns + t.name());
            assertEquals(xsd + t.range(), p.getRequiredProperty(RDFS.range).getResource().getURI(), t.name());
            assertEquals(t.en(), p.getProperty(RDFS.label, "en").getString(), t.name());
            assertEquals(t.no(), p.getProperty(RDFS.label, "no").getString(), t.name());
            assertEquals("commercial", p.getRequiredProperty(privateSet).getString(), t.name());
            assertNull(p.getProperty(RDFS.domain), t.name());
            assertNull(p.getProperty(domainIncludes), t.name());
        }
        for (String old : List.of("monthlyRent", "monthlyServiceCharge")) {
            assertNull(model.getResource(ns + old).getProperty(RDF.type), old + " must be gone");
        }
    }

    @Test
    void newPriceIsACommercialTermOnModel() {
        Model model = loadCommonModel();
        String ns = "http://taxonomy.sirktek.no/common#";
        Resource p = model.getResource(ns + "newPriceExVAT");
        assertEquals("http://www.w3.org/2001/XMLSchema#decimal",
                p.getRequiredProperty(RDFS.range).getResource().getURI());
        assertEquals("New price (excl. VAT)", p.getProperty(RDFS.label, "en").getString());
        assertEquals("Nypris (eks. mva)", p.getProperty(RDFS.label, "no").getString());
        assertEquals("commercial", p.getRequiredProperty(model.createProperty(ns + "privateSet")).getString());
        assertNull(p.getProperty(RDFS.domain));
        assertEquals(ns + "Model", p.getRequiredProperty(model.createProperty("https://schema.org/domainIncludes"))
                .getResource().getURI());

        PropertyDefinition def = taxonomyService.getCategoryByClassName("Model").orElseThrow().properties().stream()
                .filter(d -> d.name().equals("newPriceExVAT")).findFirst().orElseThrow();
        assertEquals("commercial", def.privateSet());
    }

    @Test
    void sharedAssetPropertiesAreDeclaredWithoutDomain() {
        Model model = loadCommonModel();
        String ns = "http://taxonomy.sirktek.no/common#";
        String xsd = "http://www.w3.org/2001/XMLSchema#";
        Property privateSet = model.createProperty(ns + "privateSet");
        Property domainIncludes = model.createProperty("https://schema.org/domainIncludes");

        record Term(String name, String range, String en, String no) { }
        for (Term t : List.of(
                new Term("color", ns + "Color", "Color", "Farge"),
                new Term("material", xsd + "string", "Material", "Materiale"),
                new Term("variant", xsd + "string", "Variant", "Variant"),
                new Term("serialNumber", xsd + "string", "Serial Number", "Serienummer"),
                new Term("model", ns + "Model", "Model", "Modell"),
                new Term("operationsAndMaintenanceManual", xsd + "anyURI",
                        "Operations and Maintenance Manual", "Drift- og vedlikeholdshåndbok"),
                new Term("length", xsd + "decimal", "Length (cm)", "Lengde (cm)"),
                new Term("width", xsd + "decimal", "Width (cm)", "Bredde (cm)"),
                new Term("height", xsd + "decimal", "Height (cm)", "Høyde (cm)"),
                new Term("weight", xsd + "decimal", "Weight (kg)", "Vekt (kg)"),
                new Term("volume", xsd + "decimal", "Volume (m³)", "Volum (m³)"),
                new Term("yearOfManufacture", xsd + "integer", "Year of manufacture", "Produksjonsår"),
                new Term("installationYear", xsd + "integer", "Installation year", "Installasjonsår"),
                new Term("expectedServiceLife", xsd + "integer", "Expected service life (years)", "Forventet levetid (år)"),
                new Term("controlChecklist", ns + "ChecklistTemplateEntry", "Checklist", "Sjekkliste"))) {
            Resource p = model.getResource(ns + t.name());
            assertEquals(t.range(), p.getRequiredProperty(RDFS.range).getResource().getURI(), t.name());
            assertEquals(t.en(), p.getProperty(RDFS.label, "en").getString(), t.name());
            assertEquals(t.no(), p.getProperty(RDFS.label, "no").getString(), t.name());
            assertNull(p.getProperty(privateSet), t.name());
            assertNull(p.getProperty(RDFS.domain), t.name());
            assertNull(p.getProperty(domainIncludes), t.name());
        }

        Resource manufacturer = model.getResource(ns + "manufacturer");
        assertEquals("Vendor", manufacturer.getProperty(
                model.createProperty("http://www.w3.org/2004/02/skos/core#altLabel"), "en").getString());
        Resource year = model.getResource(ns + "yearOfManufacture");
        Property altLabel = model.createProperty("http://www.w3.org/2004/02/skos/core#altLabel");
        assertEquals("Built year", year.getProperty(altLabel, "en").getString());
        assertEquals("Byggeår", year.getProperty(altLabel, "no").getString());
        assertNull(manufacturer.getProperty(RDFS.domain));
        assertEquals(Set.of(ns + "Model", ns + "Resource"),
                manufacturer.listProperties(domainIncludes).mapWith(st -> st.getResource().getURI()).toSet());
    }

    @Test
    void colorIsIsccNbsLevelOnePlusThreeExtrasWithSwatches() {
        Model model = loadCommonModel();
        String ns = "http://taxonomy.sirktek.no/common#";
        Property notation = model.createProperty("http://www.w3.org/2004/02/skos/core#notation");
        Property swatch = model.createProperty(ns + "swatch");
        Property domainIncludes = model.createProperty("https://schema.org/domainIncludes");

        Resource colorClass = model.getResource(ns + "Color");
        assertTrue(colorClass.getProperty(RDFS.comment, "en").getString().contains("NIST Special Publication 440"));

        record C(String name, String en, String no, String hex) { }
        List<C> expected = List.of(
                new C("Pink", "Pink", "Rosa", "#ea9399"),
                new C("Red", "Red", "Rød", "#bc3f4a"),
                new C("Orange", "Orange", "Oransje", "#ed872d"),
                new C("Brown", "Brown", "Brun", "#80461b"),
                new C("Yellow", "Yellow", "Gul", "#d4af37"),
                new C("Olive", "Olive", "Oliven", "#665d1e"),
                new C("YellowGreen", "Yellow green", "Gulgrønn", "#7e9f2e"),
                new C("Green", "Green", "Grønn", "#007959"),
                new C("Blue", "Blue", "Blå", "#0067a5"),
                new C("Purple", "Purple", "Lilla", "#875692"),
                new C("White", "White", "Hvit", "#f2f3f4"),
                new C("Gray", "Gray", "Grå", "#848482"),
                new C("Black", "Black", "Svart", "#222222"),
                new C("Metallic", "Metallic", "Metallisk", "#c0c0c0"),
                new C("Transparent", "Transparent", "Gjennomsiktig", null),
                new C("Multicolored", "Multicolored", "Flerfarget", null));
        Set<String> extras = Set.of("Metallic", "Transparent", "Multicolored");

        List<Resource> individuals = model.listResourcesWithProperty(RDF.type, colorClass).toList();
        assertEquals(16, individuals.size());
        for (int i = 0; i < expected.size(); i++) {
            C c = expected.get(i);
            Resource r = model.getResource(ns + c.name());
            assertTrue(r.hasProperty(RDF.type, colorClass), c.name());
            assertEquals(c.en(), r.getProperty(RDFS.label, "en").getString(), c.name());
            assertEquals(c.no(), r.getProperty(RDFS.label, "no").getString(), c.name());
            assertEquals(String.format("%02d", i + 1), r.getProperty(notation).getString(), c.name());
            if (extras.contains(c.name())) {
                assertTrue(r.getProperty(RDFS.comment, "en").getString().contains("Not an ISCC–NBS category"), c.name());
            } else {
                assertNull(r.getProperty(RDFS.comment), c.name());
            }
            if (c.hex() == null) {
                assertNull(r.getProperty(swatch), c.name());
            } else {
                String hex = r.getRequiredProperty(swatch).getString();
                assertEquals(c.hex(), hex, c.name());
                assertTrue(hex.matches("^#[0-9a-f]{6}$"), c.name());
            }
        }

        Resource sw = model.getResource(ns + "swatch");
        assertEquals("http://www.w3.org/2001/XMLSchema#string", sw.getRequiredProperty(RDFS.range).getResource().getURI());
        assertEquals("Swatch", sw.getProperty(RDFS.label, "en").getString());
        assertEquals("Fargeprøve", sw.getProperty(RDFS.label, "no").getString());
        assertTrue(sw.getProperty(RDFS.comment, "en").getString().contains("Jaffer"));
        assertNull(sw.getProperty(RDFS.domain));
        assertNull(sw.getProperty(domainIncludes));
    }

    @Test
    void everyDescribedCommonClassHasANorwegianDescription() {
        List<CategoryInfo> all = new java.util.ArrayList<>();
        collect(taxonomyService.loadBaseTaxonomy().rootCategories(), all);
        for (CategoryInfo c : all) {
            if (c.description() != null) {
                assertNotNull(c.norwegianDescription(), c.className() + " lacks an rdfs:comment@no");
            }
        }
    }

    @Test
    void sharedAssetPropertiesAttachToNoCommonsCategory() {
        List<CategoryInfo> all = new java.util.ArrayList<>();
        collect(taxonomyService.loadBaseTaxonomy().rootCategories(), all);
        for (CategoryInfo c : all) {
            Set<String> names = c.properties().stream().map(p -> p.name()).collect(Collectors.toSet());
            assertTrue(names.stream().noneMatch(n -> Set.of("weight", "color", "swatch", "serialNumber", "yearOfManufacture", "expectedServiceLife").contains(n)),
                    c.className() + " has " + names);
        }
    }

    private static void collect(List<CategoryInfo> cats, List<CategoryInfo> out) {
        for (CategoryInfo c : cats) {
            out.add(c);
            collect(c.children(), out);
        }
    }

    @Test
    void loaderSurfacesJurisdictionOnPropertyDefinition() {
        TaxonomyTree tree = new CommonRdfsTaxonomyLoader()
                .loadTaxonomyFromResource("/taxonomy/test-jurisdiction.ttl");
        CategoryInfo asset = tree.rootCategories().stream()
                .filter(c -> "TestAsset".equals(c.className()))
                .findFirst().orElseThrow();
        Map<String, PropertyDefinition> props = asset.properties().stream()
                .collect(Collectors.toMap(PropertyDefinition::name, p -> p));

        assertEquals("NO", props.get("norwegianOnly").jurisdiction());
        assertNull(props.get("everywhere").jurisdiction());
        assertTrue(props.get("everywhere").enumValues().isEmpty(), "xsd:string has no enum values");
    }

    @Test
    void loaderExposesEnumerationValuesWithPerValueJurisdiction() {
        TaxonomyTree tree = new CommonRdfsTaxonomyLoader()
                .loadTaxonomyFromResource("/taxonomy/test-jurisdiction.ttl");
        PropertyDefinition taxClass = tree.rootCategories().stream()
                .filter(c -> "TestAsset".equals(c.className()))
                .flatMap(c -> c.properties().stream())
                .filter(p -> "taxClass".equals(p.name()))
                .findFirst().orElseThrow();

        assertNull(taxClass.jurisdiction(), "the property itself is global");
        List<EnumValue> values = taxClass.enumValues();
        assertEquals(List.of("TestClassGbMain", "TestClassGlobal", "TestClassNoA", "TestClassNoB"),
                values.stream().map(EnumValue::name).toList(),
                "sorted by notation (absent first), then name");

        EnumValue noB = values.stream().filter(v -> "b".equals(v.notation())).findFirst().orElseThrow();
        assertEquals("NO", noB.jurisdiction());
        assertEquals("Norwegian B", noB.englishLabel());
        assertEquals("Norsk B", noB.norwegianLabel());
        assertEquals("second", noB.description());
        assertEquals(Map.of("depreciationRate", "20"), noB.attributes());
        assertEquals("http://taxonomy.sirktek.no/common#TestClassNoB", noB.uri());

        assertEquals("GB", values.stream().filter(v -> "TestClassGbMain".equals(v.name()))
                .findFirst().orElseThrow().jurisdiction());
        assertNull(values.stream().filter(v -> "TestClassGlobal".equals(v.name()))
                .findFirst().orElseThrow().jurisdiction());

        // What a consumer does for a Norwegian organisation:
        List<String> forNorway = values.stream()
                .filter(v -> v.jurisdiction() == null || "NO".equals(v.jurisdiction()))
                .map(EnumValue::name).toList();
        assertEquals(List.of("TestClassGlobal", "TestClassNoA", "TestClassNoB"), forNorway);
    }

    private Model loadCommonModel() {
        Model model = ModelFactory.createDefaultModel();
        try (InputStream in = getClass().getResourceAsStream("/taxonomy/common-base.ttl")) {
            assertNotNull(in, "common-base.ttl missing from classpath");
            model.read(in, null, "TURTLE");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
        return model;
    }

    @Test
    void rangeMarkerClassesHaveNoProperties() {
        for (String marker : List.of("EmissionEntry", "ConsistsOfEntry", "EnergySourceEntry", "AllocationEntry", "AssetValuationEntry")) {
            CategoryInfo cat = taxonomyService.getCategoryByClassName(marker).orElseThrow();
            assertEquals(0, cat.properties().size(),
                    marker + " is a property-range marker — should declare no rdf:Property of its own");
        }
    }
}
