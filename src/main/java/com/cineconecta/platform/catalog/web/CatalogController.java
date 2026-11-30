package com.cineconecta.platform.catalog.web;

import com.cineconecta.platform.catalog.ContentType;
import com.cineconecta.platform.catalog.ViewerContext;
import com.cineconecta.platform.catalog.dtos.ContentSearchFilter;
import com.cineconecta.platform.catalog.exceptions.ContentNotFoundException;
import com.cineconecta.platform.catalog.services.CatalogSearchService;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Catálogo visto por el usuario: buscar y abrir un contenido. Solo muestra lo publicado que la
 * clasificación del perfil permite. Que haya un perfil activo con suscripción vigente se garantiza
 * ANTES de llegar aquí (seguridad / ViewerContext); este controlador solo aplica el tope de
 * clasificación que el servidor le da.
 */
@Controller
@RequestMapping("/catalog")
public class CatalogController {

    private final CatalogSearchService search;
    private final ViewerContext viewer;

    @Autowired
    public CatalogController(CatalogSearchService search, ViewerContext viewer) {
        this.search = search;
        this.viewer = viewer;
    }

    /**
     * Página completa, o solo el fragmento de resultados cuando la pide htmx (cabecera HX-Request),
     * para actualizar la lista sin recargar la página.
     */
    @GetMapping
    public String search(@Valid @ModelAttribute("filter") ContentSearchFilter filter, BindingResult result,
                         @RequestHeader(value = "HX-Request", required = false) String htmxRequest,
                         Model model) {
        ContentSearchFilter effective = filter;
        if (filter == null || result.hasErrors()) {
            // Filtros ilegibles o inválidos (p. ej. ?type=xyz): se muestra el catálogo sin filtrar, con un aviso.
            effective = ContentSearchFilter.none();
            model.addAttribute("filter", effective);
            model.addAttribute("error", "Algún filtro no es válido y se ignoró");
        }
        model.addAttribute("page", search.search(viewer.maxAgeRating(), effective));
        if (htmxRequest == null) {
            // El formulario solo se dibuja en la página completa; htmx actualiza únicamente los resultados.
            int maxAge = viewer.maxAgeRating();
            Locale spanish = Locale.forLanguageTag("es");
            model.addAttribute("genreOptions", options(
                    withSelected(search.availableGenres(maxAge), effective.genres()),
                    genre -> capitalize(genre, spanish)));
            model.addAttribute("typeOptions", options(
                    Arrays.stream(ContentType.values()).map(Enum::name).toList(),
                    name -> ContentType.valueOf(name).label()));
            model.addAttribute("audioOptions", options(
                    withSelected(search.availableAudioLanguages(maxAge), effective.audioLanguages()),
                    code -> capitalize(Locale.forLanguageTag(code).getDisplayLanguage(spanish), spanish, code)));
            model.addAttribute("selectedGenreKeys", keys(effective.genres()));
            model.addAttribute("selectedTypeKeys", keys(effective.types().stream().map(Enum::name).toList()));
            model.addAttribute("selectedAudioKeys", keys(effective.audioLanguages()));
        }
        return htmxRequest != null ? "catalog/search :: results" : "catalog/search";
    }

    /** Las opciones disponibles más las ya elegidas (sin distinguir mayúsculas), aunque ya no tengan títulos. */
    private static List<String> withSelected(List<String> available, List<String> selected) {
        List<String> options = new ArrayList<>(available);
        for (String value : selected) {
            if (options.stream().noneMatch(option -> option.equalsIgnoreCase(value))) {
                options.add(value);
            }
        }
        return options;
    }

    /** Valor → texto para mostrar, conservando el orden recibido. */
    private static Map<String, String> options(List<String> values, Function<String, String> label) {
        Map<String, String> options = new LinkedHashMap<>();
        values.forEach(value -> options.put(value, label.apply(value)));
        return options;
    }

    /** Claves en minúsculas de lo elegido, para marcar casillas sin distinguir mayúsculas. */
    private static Set<String> keys(List<String> selected) {
        return selected.stream().map(value -> value.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    private static String capitalize(String text, Locale locale) {
        return capitalize(text, locale, text);
    }

    /** Primera letra en mayúscula ("español" → "Español"); si el texto viene vacío usa el de respaldo. */
    private static String capitalize(String text, Locale locale, String fallback) {
        String value = text == null || text.isBlank() ? fallback : text;
        return value.substring(0, 1).toUpperCase(locale) + value.substring(1);
    }

    /** Títulos que muestra la sección del catálogo en la página de inicio. */
    static final int HOME_SECTION_SIZE = 12;

    /**
     * Sección "Catálogo" de la página de inicio, que la carga con htmx: los títulos más recientes
     * que el perfil en uso puede ver. No redirige: sin perfil elegido o sin suscripción vigente
     * responde vacío, y la página de inicio queda como estaba.
     */
    @GetMapping("/home-section")
    public String homeSection(Model model) {
        viewer.allowedMaxAgeRating().ifPresent(maxAgeRating -> model.addAttribute("titles",
                search.search(maxAgeRating, new ContentSearchFilter(
                        null, null, null, null, null, 0, HOME_SECTION_SIZE)).getContent()));
        return "catalog/fragments/home-section :: home-section";
    }

    /** Abre un contenido (en una serie, con sus temporadas y episodios). Si no es accesible: 404. */
    @GetMapping("/{id}")
    public String detail(@PathVariable String id, @RequestParam(required = false) String ok, Model model) {
        if ("playback-finished".equals(ok)) {
            model.addAttribute("success", "Terminaste la reproducción.");
        }
        model.addAttribute("content", search.findAccessible(id, viewer.maxAgeRating())
                .orElseThrow(() -> new ContentNotFoundException("El contenido no está disponible")));
        return "catalog/detail";
    }
}
