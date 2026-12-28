package org.openprovenance.prov.template.compiler.configuration;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Templates Project Configuration, defined in schema template-project.json */
public class TemplatesProjectConfiguration {
    public String destination;
       
    public String version;  
    public String name;
    public String group;
    public String description;
    public String documentation;

    public String root_package;
    public String variableCheck;

    /** T31: path of the application's privacy policy (methods and overrides of the templates' data-protection annotations). */
    public String privacy;

    public String script;
    public String script_dir;
    public String python_dir;
    public String javascript_dir;
    public String rust_dir;
    /**
     * RS2: the name of the Rust crate of this catalogue. When given (with {@code rust_dir}), the compiler writes a library crate around
     * the generated Rust: its {@code Cargo.toml}, {@code lib.rs} and module files. The crate's root is the parent of {@code rust_dir}
     * when that directory is named {@code src}, and {@code rust_dir} itself otherwise. Cargo is not run.
     */
    public String rust_crate;
    /**
     * RS3: where cargo finds the crate {@code provstore-api}, for the crate named by {@code rust_crate}: a path (relative to that crate's
     * root, or absolute) or a version requirement. With it, the crate has the feature {@code store}, under which its beans of inputs
     * implement the store's trait.
     */
    public String rust_store_api;
    /**
     * DR5: where cargo finds the crate {@code prov-model}, for the crate named by {@code rust_crate}: a path (relative to that crate's
     * root, or absolute) or a version requirement. With it, the crate has a builder of documents for each template, beside its bean.
     */
    public String rust_prov_model;
    /**
     * DR7: where cargo finds the crate {@code provstore-server}, for the crate named by {@code rust_crate}: a path (relative to that
     * crate's root, or absolute) or a version requirement. With it, and with {@code rust_prov_model} and {@code sqlFile}, the crate has
     * the feature {@code server}, under which it is also a program: the provenance service of this catalogue.
     */
    public String rust_store_server;

    public boolean integrator;
    /** T71: no longer used, but still read, so that the catalogues that have it are not refused: javascript_dir gives the JavaScript. */
    public boolean jsweet;
    /**
     * T49 (H8): the request and reply classes of the catalogue's subtypes carry Jackson's annotations: a field whose name is not
     * its JSON key is named by the key ({@code @JsonProperty}), and a request's map of the other keys takes and gives the members
     * no field names ({@code @JsonAnySetter}, {@code @JsonAnyGetter}), so any Jackson mapper reads and writes the message's JSON
     * through the class. Off by default: the classes are unchanged.
     */
    public boolean jacksonNames;

    public String jsonschema;
    /** T36 stage 5: the Turtle file describing the catalogue's subtypes and in-JSON values (written beside the JSON schema); needs {@link #turtleNamespace}. */
    public String turtle;
    /** T36 stage 5: the namespace (an IRI) of the terms of the Turtle file: the catalogue's templates, subtypes and in-JSON values. */
    public String turtleNamespace;
    public String sqlFile;
    public List<String> search;

    public Map<String,InterfaceDeclaration> interfaces;

    @JsonProperty("past-generators")
    public Map<String, Generator> generators;


    @Override
    public String toString() {
        return "TemplatesProjectConfiguration{" +
                "destination='" + destination + '\'' +
                ", version='" + version + '\'' +
                ", name='" + name + '\'' +
                ", group='" + group + '\'' +
                ", description='" + description + '\'' +
                ", documentation='" + documentation + '\'' +
                ", root_package='" + root_package + '\'' +
                ", variableCheck='" + variableCheck + '\'' +
                ", privacy='" + privacy + '\'' +
                ", script='" + script + '\'' +
                ", script_dir='" + script_dir + '\'' +
                ", python_dir='" + python_dir + '\'' +
                ", javascript_dir='" + javascript_dir + '\'' +
                ", rust_dir='" + rust_dir + '\'' +
                ", integrator=" + integrator +
                ", jsweet=" + jsweet +
                ", jsonschema='" + jsonschema + '\'' +
                ", sqlFile='" + sqlFile + '\'' +
                ", search=" + search +
                ", interfaces=" + interfaces +
                ", generators=" + generators +
                ", templates=" + Arrays.toString(templates) +
                ", sqlTables=" + sqlTables +
                '}';
    }


    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "@type")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = SimpleTemplateCompilerConfig.class, name = "simple"),
            @JsonSubTypes.Type(value = CompositeTemplateCompilerConfig.class, name = "composite"),
            @JsonSubTypes.Type(value = SubtypeTemplateCompilerConfig.class, name = "subtype")
    })
    @JsonProperty("templates")
    public TemplateCompilerConfig [] templates;

    @JsonProperty("sql.tables")
    public Map<String,Map<String,String>> sqlTables;

    /** T49 (H2): the catalogue's record types, named by the {@code @record} of in-JSON values. Experimental. */
    @JsonProperty("records")
    public RecordConfig [] records;


}
