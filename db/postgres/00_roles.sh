#!/usr/bin/env bash
# =============================================================================
# CineConecta · PostgreSQL · 00_roles.sh
# Usuarios del motor, extensión y esquema.
#
# Las contraseñas NO están en el repositorio: se leen de estas variables de entorno
# (en Docker vienen del archivo .env, a través de docker-compose.yaml):
#   CINE_OWNER_PASSWORD   dueño del esquema (cine_owner)
#   CINE_APP_PASSWORD     conexión de la aplicación (cine_app)
#   CINE_REPORT_PASSWORD  informes, solo lectura (cine_report)
#
# Se ejecuta con un usuario administrador:
#   * Local (Docker): el contenedor lo corre solo al crearse, con POSTGRES_USER.
#   * Neon / Supabase: con la cadena de conexión del dueño del proyecto en PSQL_URL:
#       PSQL_URL="postgresql://..." CINE_OWNER_PASSWORD=... CINE_APP_PASSWORD=... \
#       CINE_REPORT_PASSWORD=... bash db/postgres/00_roles.sh
#
# Es un .sh (y no un .sql) para recibir las contraseñas como variables de psql (:'...'),
# que psql escapa como texto. Si el archivo no es ejecutable, el contenedor lo carga con
# "source": por eso no usa "set -e" (cambiaría el comportamiento del resto del arranque).
# =============================================================================

for variable in CINE_OWNER_PASSWORD CINE_APP_PASSWORD CINE_REPORT_PASSWORD; do
  if [ -z "${!variable:-}" ]; then
    echo "00_roles.sh: falta la variable $variable. Defínala en el archivo .env (ver README)." >&2
    exit 1
  fi
done

if [ -n "${PSQL_URL:-}" ]; then
  roles_target=("$PSQL_URL")
else
  roles_target=(--username "$POSTGRES_USER" --dbname "$POSTGRES_DB")
fi

psql -v ON_ERROR_STOP=1 "${roles_target[@]}" \
  -v owner_password="$CINE_OWNER_PASSWORD" \
  -v app_password="$CINE_APP_PASSWORD" \
  -v report_password="$CINE_REPORT_PASSWORD" <<'SQL'
-- Dueño del esquema: ejecuta DDL y cargas. La aplicación nunca lo usa.
CREATE ROLE cine_owner LOGIN PASSWORD :'owner_password';

-- Conexión de la aplicación: SELECT/INSERT/UPDATE acotados, sin DELETE (ver 02_grants.sql).
CREATE ROLE cine_app LOGIN PASSWORD :'app_password';

-- Informes: solo lectura.
CREATE ROLE cine_report LOGIN PASSWORD :'report_password';

-- Permite que el administrador actual ejecute los siguientes scripts como cine_owner
-- (en PostgreSQL 16+ quien crea un rol no lo "usa" automáticamente).
GRANT cine_owner TO CURRENT_USER;

-- btree_gist permite combinar "=" sobre enteros con "&&" sobre rangos en una
-- restricción EXCLUDE (sin períodos superpuestos por cuenta).
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE SCHEMA cineconecta AUTHORIZATION cine_owner;

ALTER ROLE cine_owner  SET search_path = cineconecta, public;
ALTER ROLE cine_app    SET search_path = cineconecta, public;
ALTER ROLE cine_report SET search_path = cineconecta, public;
SQL
