/*******************************************************************************************************
 *
 * PreferenceStoreMigration.java, in gama.api, is part of the source code of the GAMA modeling and simulation platform.
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.api.utils.prefs;

import java.util.Map;
import java.util.Set;

/** Performs one-time migrations of values in the global preference store before preferences are registered. */
final class PreferenceStoreMigration {

	private static final String VERSION_KEY = "pref_preferences_version";
	private static final int CURRENT_VERSION = 1;

	private static final Map<String, String> LEGACY_DEFAULTS = Map.ofEntries(
			Map.entry("pref_assignment_color_dark", color("#FFFFFF")),
			Map.entry("pref_assignment_color_light", color("#323232")),
			Map.entry("pref_binary_color_dark", color("#A3E622")),
			Map.entry("pref_binary_color_light", color("#2E5D4E")),
			Map.entry("pref_chart_quality", "0.8"),
			Map.entry("pref_comment_color_dark", color("#388EC1")),
			Map.entry("pref_comment_color_light", color("#3F7F5F")),
			Map.entry("pref_date_custom_formatter", "yyyy-MM-dd HH:mm:ss"),
			Map.entry("pref_default_color_dark", color("#FFFFFF")),
			Map.entry("pref_default_color_light", color("#000000")),
			Map.entry("pref_display_background_color", color("#FFFFFF")),
			Map.entry("pref_display_default_color", color("#FFFF00")),
			Map.entry("pref_display_highlight_color", color("#00C8C8")),
			Map.entry("pref_display_light_intensity", "160"),
			Map.entry("pref_enable_server", "true"),
			Map.entry("pref_experiment_expand_params", "false"),
			Map.entry("pref_facet_color_dark", color("#F39F3E")),
			Map.entry("pref_facet_color_light", color("#9A4847")),
			Map.entry("pref_field_color_light", color("#7D7D00")),
			Map.entry("pref_keyword_color_dark", color("#CC6C1D")),
			Map.entry("pref_keyword_color_light", color("#7F0055")),
			Map.entry("pref_number_color_dark", color("#6796BA")),
			Map.entry("pref_number_color_light", color("#7D7D7D")),
			Map.entry("pref_pragma_color_dark", color("#FFFFFF")),
			Map.entry("pref_pragma_color_light", color("#7A7A7A")),
			Map.entry("pref_punctuation_color_dark", color("#B4B4B4")),
			Map.entry("pref_punctuation_color_light", color("#000000")),
			Map.entry("pref_reserved_color_dark", color("#A6A6A6")),
			Map.entry("pref_reserved_color_light", color("#000000")),
			Map.entry("pref_simulation_colors", "Diverging (11 colors)"),
			Map.entry("pref_string_color_dark", color("#8DDAF8")),
			Map.entry("pref_string_color_light", color("#74A7FB")),
			Map.entry("pref_task_color_dark", color("#808080")),
			Map.entry("pref_task_color_light", color("#96846A")),
			Map.entry("pref_typeDef_color_dark", color("#CC6C1D")),
			Map.entry("pref_typeDef_color_light", color("#004F74")),
			Map.entry("pref_unit_color_dark", color("#A6A6A6")),
			Map.entry("pref_unit_color_light", color("#000000")),
			Map.entry("pref_varDef_color_dark", color("#E2E105")),
			Map.entry("pref_varDef_color_light", color("#000099")),
			Map.entry("pref_variable_color_dark", color("#5EC6A3")),
			Map.entry("pref_variable_color_light", color("#1C7DB4")));

	private static final Set<String> REMOVED_KEYS = Set.of("pref_optimize_path_computation", "pref_parallel_grids",
			"pref_parallel_species", "pref_parallel_simulations", "pref_parallel_simulations_all",
			"pref_parallel_threshold", "pref_synchronize_quadtree", "pref_error_text_color",
			"pref_warning_text_color");

	private PreferenceStoreMigration() {}

	static void migrate(final IGamaPreferenceStore store) {
		final int version;
		try {
			version = Integer.parseInt(store.getInStore(VERSION_KEY, "0"));
		} catch (final NumberFormatException e) {
			throw new IllegalStateException("Invalid GAMA preference migration version", e);
		}
		if (version >= CURRENT_VERSION) return;

		for (final String theme : Set.of("light", "dark")) {
			migrateSyntaxTheme(store, theme);
		}

		LEGACY_DEFAULTS.forEach((key, legacyDefault) -> {
			if (isSyntaxColor(key)) return;
			if (legacyDefault.equals(store.getInStore(key, null))) { store.removeFromStore(key); }
		});
		REMOVED_KEYS.forEach(store::removeFromStore);
		store.putInStore(VERSION_KEY, Integer.toString(CURRENT_VERSION));
	}

	private static void migrateSyntaxTheme(final IGamaPreferenceStore store, final String theme) {
		final String suffix = "_" + theme;
		final boolean hasCustomizedColor = LEGACY_DEFAULTS.entrySet().stream()
				.filter(entry -> isSyntaxColor(entry.getKey()) && entry.getKey().endsWith(suffix))
				.anyMatch(entry -> {
					final String stored = store.getInStore(entry.getKey(), null);
					return stored != null && !entry.getValue().equals(stored);
				});
		if (hasCustomizedColor) {
			store.putInStore("pref_syntax_use_default_colors_" + theme, "false");
			return;
		}

		final String switchKey = "pref_syntax_use_default_colors_" + theme;
		if (store.getInStore(switchKey, null) != null) return;
		LEGACY_DEFAULTS.forEach((key, legacyDefault) -> {
			if (isSyntaxColor(key) && key.endsWith(suffix)
					&& legacyDefault.equals(store.getInStore(key, null))) {
				store.removeFromStore(key);
			}
		});
	}

	private static boolean isSyntaxColor(final String key) {
		return key.startsWith("pref_") && (key.endsWith("_light") || key.endsWith("_dark"));
	}

	private static String color(final String value) {
		final String hex = value.startsWith("#") ? value.substring(1) : value;
		return Integer.toString((int) (0xFF000000L | Long.parseLong(hex, 16)));
	}
}
