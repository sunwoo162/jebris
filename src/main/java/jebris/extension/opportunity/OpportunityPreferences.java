package jebris.extension.opportunity;

import java.sql.SQLException;

import jebris.service.OpportunityBrief.Interest;

/**
 * A member's own decision about an opportunity (D12) and whether it matches their profile.
 * Jebris owns these decisions; storage and UI are outside P2-C, so {@link #NONE} is the default.
 */
@FunctionalInterface
public interface OpportunityPreferences {

    /** No recorded interest and no profile match: no recommendation and no update notices. */
    OpportunityPreferences NONE = (memberId, opportunityId) -> new Preference(Interest.MATCH_ONLY, false);

    Preference preference(long memberId, String opportunityId) throws SQLException;

    record Preference(Interest interest, boolean matches) {
        public Preference {
            if (interest == null) throw new IllegalArgumentException("interest");
        }
    }
}
