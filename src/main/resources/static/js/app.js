/*
 * Comportamiento común (módulo shared).
 * - Envía el token CSRF en cada petición de htmx (Spring Security lo exige con cookies).
 * - Muestra un aviso cuando una petición de htmx falla, en lugar de no hacer nada.
 */
(function () {
    "use strict";

    function meta(name) {
        var el = document.querySelector('meta[name="' + name + '"]');
        return el ? el.getAttribute("content") : null;
    }

    document.addEventListener("htmx:configRequest", function (event) {
        var token = meta("_csrf");
        var header = meta("_csrf_header");
        if (token && header) {
            event.detail.headers[header] = token;
        }
    });

    function showError(message) {
        var region = document.getElementById("cc-flash");
        if (!region) {
            return;
        }
        var alert = document.createElement("div");
        alert.className = "cc-alert cc-alert-danger cc-fade-in";
        alert.setAttribute("role", "alert");
        alert.textContent = message;
        region.replaceChildren(alert);
    }

    document.addEventListener("htmx:responseError", function (event) {
        var status = event.detail.xhr ? event.detail.xhr.status : 0;
        if (status === 401) {
            window.location.href = "/login";
            return;
        }
        if (status === 503) {
            showError("El servicio no está disponible en este momento. Intenta de nuevo en unos minutos.");
            return;
        }
        showError(status === 403
            ? "No tienes permiso para realizar esta acción."
            : "No se pudo completar la operación. Intenta de nuevo.");
    });

    document.addEventListener("htmx:sendError", function () {
        showError("No hay conexión con el servidor. Revisa tu red e intenta de nuevo.");
    });
})();

/*
 * Afiches: si la imagen de un contenido no carga (URL rota o sin conexión), se reemplaza por un
 * afiche genérico en lugar de dejar el recuadro vacío.
 */
(function () {
    "use strict";

    var FALLBACK = "/images/posters/placeholder.svg";

    function isPoster(img) {
        return img.closest(".cat-poster-frame") || img.classList.contains("cat-detail-poster");
    }

    function useFallback(img) {
        if (img.dataset.posterFallback) {
            return;
        }
        img.dataset.posterFallback = "1";
        img.src = FALLBACK;
    }

    // Fase de captura: los errores de carga de <img> no burbujean.
    document.addEventListener("error", function (event) {
        var img = event.target;
        if (img instanceof HTMLImageElement && isPoster(img)) {
            useFallback(img);
        }
    }, true);

    // Imágenes que fallaron antes de que este script cargara (o que llegan con htmx).
    function checkLoaded(root) {
        root.querySelectorAll(".cat-poster-frame img, img.cat-detail-poster").forEach(function (img) {
            if (img.complete && img.naturalWidth === 0) {
                useFallback(img);
            }
        });
    }

    document.addEventListener("DOMContentLoaded", function () { checkLoaded(document); });
    document.addEventListener("htmx:afterSwap", function (event) { checkLoaded(event.target); });
})();

/* Indica que una acción de viewing está pendiente hasta que llega la nueva página. */
(function () {
    "use strict";

    var pending = new Map();

    document.addEventListener("submit", function (event) {
        var form = event.target;
        if (event.defaultPrevented || !form.matches("form[data-pending]")) {
            return;
        }
        if (pending.has(form)) {
            event.preventDefault();
            return;
        }

        var submitter = event.submitter;
        var action;
        if (submitter && submitter.name) {
            // El navegador omite botones desactivados al enviar el formulario.
            action = document.createElement("input");
            action.type = "hidden";
            action.name = submitter.name;
            action.value = submitter.value;
            form.append(action);
        }

        var buttons = Array.from(form.elements).filter(function (field) {
            return field.type === "submit" && !field.disabled;
        });
        var status = document.createElement("span");
        status.className = "cc-submit-status";
        status.setAttribute("role", "status");
        form.append(status);
        status.textContent = submitter?.dataset.pendingLabel || form.dataset.pending;
        pending.set(form, {buttons, action, status});
        buttons.forEach(function (button) { button.disabled = true; });
    });

    window.addEventListener("pageshow", function () {
        // Si se vuelve con el botón Atrás, la página puede restaurarse desde la caché.
        pending.forEach(function (state) {
            state.buttons.forEach(function (button) { button.disabled = false; });
            state.action?.remove();
            state.status.remove();
        });
        pending.clear();
    });
})();
