package com.enterprise.memory.app.api;

import com.enterprise.memory.knowledge.ontology.Ontology;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Машиночитаемая онтология: классы, термины/синонимы и допустимые типы связей. */
@RestController
@RequestMapping("/api/v1/ontology")
public class OntologyController {

    private final Ontology ontology;

    public OntologyController(Ontology ontology) {
        this.ontology = ontology;
    }

    @GetMapping
    public Map<String, Object> describe() {
        return ontology.describe();
    }
}
