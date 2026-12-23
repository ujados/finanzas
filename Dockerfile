# Imagen de finanzas: solo el programa. Tus datos NO van dentro; se montan en /datos al arrancar (ver compose.yaml).

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# Primero las dependencias, para que cambiar el código no obligue a descargarlas otra vez.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
COPY ejemplo ejemplo
RUN mvn -B -q package

FROM eclipse-temurin:21-jre
# La hora de España: decide qué mes es y la fecha de las fotos de patrimonio.
ENV TZ=Europe/Madrid \
    SERVER_ADDRESS=0.0.0.0
COPY --from=build /src/target/finanzas.jar /app/finanzas.jar
# Sin permisos de administrador. 1000 es el usuario normal en Linux; en Windows y Mac da igual.
USER 1000:1000
VOLUME /datos
EXPOSE 8750
ENTRYPOINT ["java", "-jar", "/app/finanzas.jar", "--root", "/datos"]
CMD ["web", "--no-browser"]
