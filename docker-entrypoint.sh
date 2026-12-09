#!/bin/sh
# Punto de entrada de la imagen del Gateway.
#
# Lee las variables de estado del archivo de secretos montado en el
# contenedor y las exporta como variables de entorno antes de
# lanzar la JVM, igual que hace el microservicio de Cuentas.

ENV_FILE="${GATEWAY_ENV_FILE:-/app/env.properties}"

if [ -f "$ENV_FILE" ]; then
  while IFS= read -r line || [ -n "$line" ]; do
    line=$(printf '%s' "$line" | tr -d '\r')
    case "$line" in
      ''|\#*) continue ;;
    esac
    key=${line%%=*}
    if [ "$key" = "$line" ]; then
      continue
    fi
    value=${line#*=}
    export "$key=$value"
  done < "$ENV_FILE"
  echo "gateway: variables de estado leidas de $ENV_FILE"
else
  echo "gateway: sin archivo $ENV_FILE; usando el entorno del contenedor"
fi

exec "$@"