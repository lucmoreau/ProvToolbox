package org.openprovenance.prov.explanation.service;

/** What the sentences are written for: HTML has links, and tags for the subject and the like; TEXT has words only. */
public enum Format {
    TEXT(0), HTML(1);

    final int option;

    Format(int option) {
        this.option = option;
    }
}
