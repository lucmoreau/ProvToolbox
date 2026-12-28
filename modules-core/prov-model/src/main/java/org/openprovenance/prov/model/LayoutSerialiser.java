package org.openprovenance.prov.model;

import java.io.File;
import java.io.IOException;
import java.util.Map;

/** A serialiser that draws a document: the formats that have the same layout can be written together, which costs one layout. */
public interface LayoutSerialiser extends ProvSerialiser {

    /** Two serialisers with equal keys lay a document out in the same way, and differ by the format that they write only. */
    Object layoutKey();

    /** The format that this serialiser writes: png, svg, ... */
    String format();

    /**
     * Writes a document in several formats, from one layout.
     *
     * @param document a {@link Document}
     * @param outputs  the file to write for each {@link #format()}, of serialisers with this {@link #layoutKey()}
     */
    void serialiseDocument(Document document, Map<String, File> outputs) throws IOException;
}
