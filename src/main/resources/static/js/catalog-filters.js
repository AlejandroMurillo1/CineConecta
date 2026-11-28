/*
 * Filtros del catálogo: desplegables de varias casillas (tipo, género, idioma). Cada uno muestra
 * lo elegido o cuántos hay, y se cierra al hacer clic fuera, al abrir otro o al pulsar Escape.
 */
(function () {
    "use strict";

    var dropdowns = Array.prototype.slice.call(document.querySelectorAll("[data-multiselect]"));
    if (!dropdowns.length) {
        return;
    }

    function refresh(dropdown) {
        var summary = dropdown.querySelector("summary");
        var checked = dropdown.querySelectorAll('input[type="checkbox"]:checked');
        if (checked.length === 0) {
            summary.textContent = summary.dataset.empty;
        } else if (checked.length <= 2) {
            summary.textContent = Array.prototype.map.call(checked, function (box) {
                return box.nextElementSibling.textContent.trim();
            }).join(", ");
        } else {
            summary.textContent = checked.length + " " + summary.dataset.many;
        }
    }

    dropdowns.forEach(function (dropdown) {
        refresh(dropdown);
        dropdown.addEventListener("change", function () {
            refresh(dropdown);
        });
        dropdown.addEventListener("toggle", function () {
            if (dropdown.open) {
                dropdowns.forEach(function (other) {
                    if (other !== dropdown) {
                        other.open = false;
                    }
                });
            }
        });
        dropdown.addEventListener("keydown", function (event) {
            if (event.key === "Escape") {
                dropdown.open = false;
                dropdown.querySelector("summary").focus();
            }
        });
    });

    document.addEventListener("click", function (event) {
        dropdowns.forEach(function (dropdown) {
            if (dropdown.open && !dropdown.contains(event.target)) {
                dropdown.open = false;
            }
        });
    });
})();
