package com.enterprise.memory.knowledge.ontology;

import com.enterprise.memory.domain.model.EntityKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OntologyTest {

    private final Ontology ontology = new Ontology();

    @Test
    @DisplayName("Встроенная онтология загружает классы, термины и связи")
    void loadsBuiltinOntology() {
        assertThat(ontology.version()).isNotBlank();
        assertThat(ontology.classes()).hasSizeGreaterThan(10);
        assertThat(ontology.terms()).isNotEmpty();
        assertThat(ontology.relations()).isNotEmpty();
        assertThat(ontology.classById("FISH")).isPresent();
        assertThat(ontology.classById("FISH").get().path()).startsWith("ENTITY/");
        assertThat(ontology.classById("ROLE").get().path()).contains("AGENT");
    }

    @Test
    @DisplayName("Опечатки и словоформы сводятся к каноническому термину онтологии")
    void resolvesTyposAndWordForms() {
        Ontology.OntologyTerm term = ontology.findTerm("карсь").orElseThrow();
        assertThat(term.canonical()).isEqualTo("карась");
        assertThat(term.classId()).isEqualTo("FISH");
        assertThat(term.kind()).isEqualTo(EntityKind.PRODUCT);
        assertThat(ontology.findTerm("КАРАСИ")).isPresent();

        Ontology.OntologyTerm hunters = ontology.findTerm("охотник").orElseThrow();
        assertThat(hunters.canonical()).isEqualTo("охотники");
        assertThat(hunters.classId()).isEqualTo("ROLE");
        assertThat(hunters.kind()).isEqualTo(EntityKind.ROLE);
    }

    @Test
    @DisplayName("Для типа без термина выбирается класс онтологии по умолчанию")
    void fallsBackToKindClass() {
        var place = ontology.classForKind(EntityKind.LOCATION);
        assertThat(place.id()).isEqualTo("PLACE");
        assertThat(place.kind()).isEqualTo(EntityKind.LOCATION);
        assertThat(ontology.metadata(place.id(), null))
                .containsEntry(Ontology.ATTR_CLASS, "PLACE")
                .containsEntry(Ontology.ATTR_LABEL, "Место")
                .containsEntry(Ontology.ATTR_PATH, "ENTITY/PLACE");
    }
}
