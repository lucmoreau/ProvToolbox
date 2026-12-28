package org.openprovenance.prov.dot;

import org.openprovenance.prov.model.Document;
import org.openprovenance.prov.model.ProvFactory;

import java.io.File;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Map;

public class ProvSerialiser implements org.openprovenance.prov.model.LayoutSerialiser {
    private final ProvFactory pFactory;
    private final String extension;
    private final Integer maxStringLength;
    private final boolean displayQualifiedRelation;
    /** Lay invalidations out as {@link ProvToDotForInvalidation} does; the {@code qualified-inv.*} formats. */
    private final boolean invalidationLayout;

    public ProvSerialiser(ProvFactory pFactory, String extension, Integer maxStringLength) {
        this.pFactory=pFactory;
        this.extension=extension;
        this.maxStringLength=maxStringLength;
        this.displayQualifiedRelation=false;
        this.invalidationLayout=false;
    }
    public ProvSerialiser(ProvFactory pFactory, String extension, Integer maxStringLength, boolean displayQualifiedRelation) {
        this(pFactory, extension, maxStringLength, displayQualifiedRelation, false);
    }
    public ProvSerialiser(ProvFactory pFactory, String extension, Integer maxStringLength, boolean displayQualifiedRelation, boolean invalidationLayout) {
        this.pFactory=pFactory;
        this.extension=extension;
        this.maxStringLength=maxStringLength;
        this.displayQualifiedRelation=displayQualifiedRelation;
        this.invalidationLayout=invalidationLayout;
    }

    public ProvSerialiser(ProvFactory pFactory, String extension) {
        this.pFactory=pFactory;
        this.extension=extension;
        this.maxStringLength=null;
        this.displayQualifiedRelation=false;
        this.invalidationLayout=false;
    }
    public ProvSerialiser(ProvFactory pFactory, String extension, boolean displayQualifiedRelation) {
        this.pFactory=pFactory;
        this.extension=extension;
        this.maxStringLength=null;
        this.displayQualifiedRelation=displayQualifiedRelation;
        this.invalidationLayout=false;
    }

    /**
     * Serializes a document to a stream
     *
     * @param out       an {@link OutputStream}
     * @param document  a {@link Document}
     * @param formatted a boolean indicating whether the output should be pretty-printed
     */
    @Override
    public void serialiseDocument(OutputStream out, Document document, boolean formatted) {
        newProvToDot().convert(document, out, extension, "title");
    }

    @Override
    public void serialiseDocument(Document document, Map<String, File> outputs) {
        newProvToDot().convert(document, outputs, "title");
    }

    @Override
    public Object layoutKey() {
        return Arrays.asList(getClass(), pFactory, maxStringLength, displayQualifiedRelation, invalidationLayout);
    }

    @Override
    public String format() {
        return extension;
    }

    private ProvToDot newProvToDot() {
        ProvToDot provToDot = invalidationLayout
                ? ProvToDotForInvalidation.newProvToDotForInvalidation(pFactory, true)
                : (displayQualifiedRelation) ? ProvToDot.newProvToDot(pFactory, true) : new ProvToDot(pFactory);
        provToDot.setMaxStringLength(maxStringLength);
        return provToDot;
    }
}
