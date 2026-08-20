package com.dep1xar.searchrinth;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Точка входа. Мод чисто клиентский: вся логика висит на клиентских событиях,
 * поэтому конструктор ничего не регистрирует на игровой шине.
 */
@Mod(SearchRinth.MOD_ID)
public class SearchRinth {

    public static final String MOD_ID = "searchrinth";
    public static final Logger LOGGER = LoggerFactory.getLogger("SearchRinth");

    public SearchRinth() {
        LOGGER.info("SearchRinth initialised (client-side mod manager)");
    }
}
