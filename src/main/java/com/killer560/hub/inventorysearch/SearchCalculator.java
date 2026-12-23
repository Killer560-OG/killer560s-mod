package com.killer560.hub.inventorysearch;

import com.killer560.hub.util.CalcParser;

/**
 * Tells a sum in the search bar ("5k*3", "10!", "2m + 5%") from something to look for. Only a text {@link CalcParser} can
 * read to its last character is a sum, so "+5%", "50% off", "wow!", "2 3" and a number on its own still search.
 */
public final class SearchCalculator {

    private SearchCalculator() {
    }

    /** @return the formatted result ({@code "1,234.5"}) when {@code query} is a sum, otherwise null. Never throws. */
    public static String resultFor(String query) {
        return CalcParser.eval(query, CalcParser.Style.SEARCH).sumAnswer();
    }

    /** @return the answer without its thousands commas ({@code "1234.5"}, a comma is a decimal point in the bar) when
     *  {@code query} is a sum, otherwise null. What Enter leaves in the bar in place of the sum. Never throws. */
    public static String answerFor(String query) {
        String shown = resultFor(query);
        return shown == null ? null : shown.replace(",", "");
    }
}
