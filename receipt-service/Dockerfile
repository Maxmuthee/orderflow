# syntax=docker/dockerfile:1
FROM mcr.microsoft.com/dotnet/sdk:10.0 AS build
WORKDIR /src
COPY global.json ./
COPY src/ReceiptService/ReceiptService.csproj src/ReceiptService/
RUN --mount=type=cache,target=/root/.nuget/packages dotnet restore src/ReceiptService/ReceiptService.csproj
COPY src/ src/
RUN --mount=type=cache,target=/root/.nuget/packages \
    dotnet publish src/ReceiptService/ReceiptService.csproj -c Release -o /app --no-restore

# Debian, not Alpine: Confluent.Kafka ships librdkafka built against glibc
FROM mcr.microsoft.com/dotnet/aspnet:10.0
WORKDIR /app
COPY --from=build /app .
ENV ASPNETCORE_HTTP_PORTS=8084
EXPOSE 8084
USER app
ENTRYPOINT ["dotnet", "ReceiptService.dll"]
