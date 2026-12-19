package org.fourz.RVNKQuests.service.reward;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ITEM reward name and lore text (#2671): list lore keeps its commas, a single string keeps the
 * old comma split, and {@code &} colour codes are translated.
 */
@DisplayName("ItemRewardText lore and colour (#2671)")
class ItemRewardTextTest {

    @Test
    @DisplayName("a lore list gives one line per entry and keeps commas")
    void listLoreOneLinePerEntry() {
        String stored = ItemRewardText.encodeLore(List.of("One harbour bell, bronze, with clapper.", "&7Rings once."));
        assertEquals(List.of("One harbour bell, bronze, with clapper.", "\u00a77Rings once."),
            ItemRewardText.parseLore(stored));
    }

    @Test
    @DisplayName("a single string keeps the old comma split")
    void stringLoreSplitsAtCommas() {
        assertEquals(List.of("Line one", "\u00a7eLine two"), ItemRewardText.parseLore("Line one, &eLine two"));
    }

    @Test
    @DisplayName("bracketed text that is not a JSON array stays a plain string")
    void bracketTextIsNotAList() {
        assertEquals(List.of("[Ancient]"), ItemRewardText.parseLore("[Ancient]"));
        assertNull(ItemRewardText.decodeLoreList("[Ancient]"));
        assertNull(ItemRewardText.decodeLoreList("[1, {\"a\":1}]"));
    }

    @Test
    @DisplayName("blank or null lore gives no lines")
    void blankLore() {
        assertTrue(ItemRewardText.parseLore(null).isEmpty());
        assertTrue(ItemRewardText.parseLore("  ").isEmpty());
    }

    @Test
    @DisplayName("& codes are translated")
    void colorize() {
        assertEquals("\u00a7eBill of Sale", ItemRewardText.colorize("&eBill of Sale"));
        assertNull(ItemRewardText.colorize(null));
    }
}
