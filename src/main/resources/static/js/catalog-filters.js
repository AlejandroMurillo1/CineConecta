/*
 * Filtros del catálogo: el desplegable de géneros (varias casillas) muestra cuántos hay elegidos
 * y se cierra al hacer clic fuera o al pulsar Escape.
 */
(function () {
    "use strict";

    var dropdown = document.getElementById("filter-genre");
    if (!dropdown) {
        return;
    }
    var summary = dropdown.querySelector("summary");

    function refresh() {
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

    dropdown.addEventListener("change", refresh);
    refresh();

    document.addEventListener("click", function (event) {
        if (dropdown.open && !dropdown.contains(event.target)) {
            dropdown.open = false;
        }
    });
    dropdown.addEventListener("keydown", function (event) {
        if (event.key === "Escape") {
            dropdown.open = false;
            summary.focus();
        }
    });
})();
