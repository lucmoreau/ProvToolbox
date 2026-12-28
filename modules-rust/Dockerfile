# The server of the provenance store, as an image that holds the program and nothing else.
#
# Built from the root of the repository, for the store embeds SQL of modules-services2/service-templates-core:
#   docker build -f modules-rust/Dockerfile -t provstore-server .
# The image has no catalogue: the descriptor (and, to install, the SQL script) are given at run time, in a volume.
# It answers no PROV documents: for these, build the service of a catalogue, with Dockerfile.catalogue.
# People sign in to the server unless PROVSTORE_ACCESS says otherwise, and it does not start until it has what this needs (see README.md, Who asks).
FROM rust:1-alpine AS build
WORKDIR /src
COPY modules-rust/Cargo.toml modules-rust/Cargo.lock modules-rust/
COPY modules-rust/prov-model modules-rust/prov-model
COPY modules-rust/provstore-api modules-rust/provstore-api
COPY modules-rust/provstore modules-rust/provstore
COPY modules-rust/provstore-server modules-rust/provstore-server
COPY modules-services2/service-templates-core/src/main/sql modules-services2/service-templates-core/src/main/sql
RUN cd modules-rust && cargo build --release --locked -p provstore-server

FROM scratch
COPY --from=build /src/modules-rust/target/release/provstore-server /provstore-server
# in a container, every interface of the container: which of the host's reaches it is said when the port is published
ENV PROVSTORE_LISTEN=0.0.0.0:7071
EXPOSE 7071
USER 65534:65534
ENTRYPOINT ["/provstore-server"]
