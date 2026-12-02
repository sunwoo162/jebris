package jebris.extension.opportunity;

/** The backend opportunity extension could not be used. Messages never carry upstream details. */
public class OpportunityUnavailableException extends Exception {
    private static final long serialVersionUID = 1L;

    public OpportunityUnavailableException(String message) {
        super(message);
    }
}
