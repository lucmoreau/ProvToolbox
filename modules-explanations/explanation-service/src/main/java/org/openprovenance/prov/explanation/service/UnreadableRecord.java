package org.openprovenance.prov.explanation.service;

/** A record that this catalogue cannot read: another template, a value missing, unknown or of a wrong type. Its message names
 *  the template and the variable, never the value. */
public class UnreadableRecord extends Exception {
    public UnreadableRecord(String message) {
        super(message);
    }
}
