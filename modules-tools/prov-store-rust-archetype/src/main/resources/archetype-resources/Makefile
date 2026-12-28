# A Rust provenance store for a template library: its image, its catalogue, its compose stack and its tests.
# See README.md. Nothing here is run by a Maven build; every target is called by hand.

include store.mk

ENV_FILE=docker.conf/.env
COMPOSE_FILE=docker.conf/docker-compose.yml
SECURED_FILE=docker.conf/docker-compose.secured.yml
SIGNIN_FILE=docker.conf/docker-compose.signin.yml
PAGES_FILE=docker.conf/docker-compose.pages.yml
ISSUER_CA_FILE=docker.conf/docker-compose.issuer-ca.yml
CATALOGUE_DIR=docker.conf/catalogue
READINGS_DIR=docker.conf/readings
EXPLAINER_DIR=docker.conf/explainer

# the compose project: one deployment of this folder (for a second one: another name, another STORE_PORT and another STORE_DATA_DIR)
STORE_PROJECT ?= $(ARTIFACT_ID)
# the port of the host's loopback address: the environment, else docker.conf/.env, else the archetype's
STORE_PORT ?= $(or $(shell sed -n 's/^STORE_PORT=//p' $(ENV_FILE) 2>/dev/null | tail -1),$(STORE_PORT_DEFAULT))
# the image of the Rust server of this catalogue: built by make image, or one that exists
STORE_IMAGE ?= $(ARTIFACT_ID)-server:$(PROVTOOLBOX_VERSION)
# ProvToolbox's source, for make image (its modules-rust/Dockerfile.catalogue) and make pages (forms.html)
PROVTOOLBOX_SRC ?=
# the crate that the template compiler wrote for this catalogue (its settings rust_dir and rust_store_server), for make image
CATALOGUE_CRATE ?=
# how the server knows who asks: signin (people sign in with a browser, programs send a token), token, or open (nobody is
# asked); the environment, else docker.conf/.env, else signin. Nothing left out makes a store open
# the store explains records (the container explainer, of EXPLAINER_IMAGE; yes if the project names libraries of plans), and delivers the page forms.html: yes or no; the
# environment, else docker.conf/.env. A browser cannot open a page with a bearer token: with token there is none
setting=$(or $(shell sed -n 's/^$(1)=//p' $(ENV_FILE) 2>/dev/null | tail -1),$(2))
STORE_ACCESS ?= $(call setting,STORE_ACCESS,signin)
EXPLAINER ?= $(call setting,EXPLAINER,$(if $(filter none,$(EXPLANATION_LIBRARIES)),no,yes))
PAGES ?= $(call setting,PAGES,yes)
EXPLAINER_IMAGE ?= $(call setting,EXPLAINER_IMAGE,explanation-service:$(PROVTOOLBOX_VERSION))
# further jars for the explanation service, separated by ':': plans in a jar of their own, what the catalogue's Java needs; and a
# record with the sentences that it must give, checked when the service starts (a file; its form: modules-explanations/explanation-service)
EXPLAINER_JARS ?=
EXPLAINER_KNOWN ?=
# the image of the Java service of the same catalogue, for the profiles viewer and compare
STORE_JAVA_IMAGE ?= $(call setting,STORE_JAVA_IMAGE,)
# the directories of readings, separated by ':': a file of an earlier directory hides the same name in a later one
STORE_READINGS ?=
# further SQL files of this deployment, separated by ':', run in this order after the catalogue's and the library's
STORE_EXTRA_SQL ?=
# the profiles of docker.up: viewer, compare, or both, separated by ',' (an open store only)
PROFILES ?=
# what every path of the server starts with: the environment, else docker.conf/.env (empty there: no prefix), else the
# Java service's, so that a client has the same address for both
ifeq ($(origin STORE_PATH_PREFIX),undefined)
STORE_PATH_PREFIX := $(if $(shell grep '^STORE_PATH_PREFIX=' $(ENV_FILE) 2>/dev/null),$(shell sed -n 's/^STORE_PATH_PREFIX=//p' $(ENV_FILE) | tail -1),$(STORE_CONTEXT)/provapi)
endif
MVN ?= mvn

# the path of the pages and of the sign-in: the context, unless the paths of the server are elsewhere
STORE_OWN_CONTEXT := $(if $(filter $(STORE_CONTEXT) $(STORE_CONTEXT)/%,$(STORE_PATH_PREFIX)),$(STORE_CONTEXT),$(STORE_PATH_PREFIX))
# the store's address as browsers show it: a sign-in needs one
STORE_PUBLIC_URL ?= $(call setting,STORE_PUBLIC_URL,$(if $(filter signin,$(STORE_ACCESS)),http://localhost:$(STORE_PORT)))

export STORE_PROJECT STORE_PORT STORE_IMAGE STORE_DB_NAME STORE_CONTEXT STORE_OWN_CONTEXT STORE_PATH_PREFIX STORE_PUBLIC_URL STORE_ACCESS EXPLAINER_IMAGE CATALOGUE_PACKAGE EXPLANATION_LIBRARIES
export EXPLANATION_PLANS_NAMED=$(filter-out template,$(EXPLANATION_PLANS))
ifneq ($(STORE_JAVA_IMAGE),)
export STORE_JAVA_IMAGE
endif

comma:=,
PROFILE_LIST=$(subst $(comma), ,$(PROFILES))
SIGNIN=$(filter signin,$(STORE_ACCESS))
SECURED=$(filter signin token,$(STORE_ACCESS))
# the issuer's certificate is of a private authority: its file is named in .env
ISSUER_CA=$(shell grep -E '^STORE_ISSUER_CA=.' $(ENV_FILE) 2>/dev/null)
WITH_PAGES=$(if $(filter token,$(STORE_ACCESS)),,$(filter yes,$(PAGES)))
WITH_EXPLAINER=$(filter yes,$(EXPLAINER))
# the store's address for whoever reads a document: its identifiers start with it, and with /provapi
STORE_PROV_HOST ?= $(call setting,STORE_PROV_HOST,$(or $(STORE_PUBLIC_URL),http://localhost:$(STORE_PORT))$(STORE_CONTEXT))
export STORE_PROV_HOST
ifneq ($(WITH_EXPLAINER),)
export PROVSTORE_EXPLAINER=http://explainer:7094
ifneq ($(wildcard $(EXPLAINER_DIR)/known.json),)
export EXPLAINER_KNOWN_FILE=/app/catalogue/known.json
endif
endif
COMPOSE=docker compose --project-name $(STORE_PROJECT) -f $(COMPOSE_FILE) $(if $(SECURED),-f $(SECURED_FILE) $(if $(SIGNIN),-f $(SIGNIN_FILE)) $(if $(ISSUER_CA),-f $(ISSUER_CA_FILE))) $(if $(WITH_PAGES),-f $(PAGES_FILE)) --env-file $(ENV_FILE) $(if $(WITH_EXPLAINER),--profile explainer) $(foreach p,$(PROFILE_LIST),--profile $(p))
# for what is there already (its state, its log, its end): needs nothing of who may ask, which may not be said yet
COMPOSE_ANY=docker compose --project-name $(STORE_PROJECT) -f $(COMPOSE_FILE) --env-file $(ENV_FILE)
ALL_PROFILES=--profile explainer --profile viewer --profile compare
SCRIPT_ENV=STORE_URL=http://127.0.0.1:$(STORE_PORT)$(STORE_PATH_PREFIX) ENV_FILE=$(ENV_FILE) COMPOSE_FILE=$(COMPOSE_FILE) STORE_PROJECT=$(STORE_PROJECT) STORE_DB_NAME=$(STORE_DB_NAME) WITH_EXPLAINER=$(WITH_EXPLAINER) \
    STORE_ACCESS=$(STORE_ACCESS) PAGES_URL=$(if $(WITH_PAGES),http://127.0.0.1:$(STORE_PORT)$(STORE_CONTEXT))

help:
	@echo "make image PROVTOOLBOX_SRC=… CATALOGUE_CRATE=…   the image of this catalogue's Rust server ($(STORE_IMAGE))"
	@echo "make explainer.image PROVTOOLBOX_SRC=…   the image of the explanation service ($(EXPLAINER_IMAGE)), of any catalogue"
	@echo "make catalogue                 the catalogue (SQL, descriptor), the further SQL and the readings into docker.conf"
	@echo "                               STORE_READINGS=dir[:dir…]  STORE_EXTRA_SQL=file[:file…]"
	@echo "                               EXPLAINER_JARS=jar[:jar…]  EXPLAINER_KNOWN=file"
	@echo "make pages PROVTOOLBOX_SRC=…   forms.html and what it loads, into docker.conf/pages/site"
	@echo "make env [STORE_ACCESS=open|token]   docker.conf/.env with passwords drawn at random, if there is none. Without"
	@echo "                               STORE_ACCESS people sign in: name the issuer and its client there (docker.conf/env.example)"
	@echo "make config.check              the compose file, with this configuration, is valid"
	@echo "make install                   the database, and the catalogue installed in it (twice changes nothing)"
	@echo "make docker.up [PROFILES=viewer,compare]   the stack (project $(STORE_PROJECT), port $(STORE_PORT))"
	@echo "                               EXPLAINER=no, PAGES=no: without the explanations ($(EXPLAINER_IMAGE)), without the page"
	@echo "                               who asks: STORE_ACCESS=$(STORE_ACCESS) (signin, token or open; README.md, Security)"
	@echo "make docker.ps | docker.logs | docker.stop | docker.down | docker.destroy (the data too)"
	@echo "make test.store                health, a record, its key again, a reading, a reading that is not there"
	@echo "                               documents, a drawing, an explanation, the page and the addresses it describes"
	@echo "                               (a secured store: STORE_BEARER=<an access token>, in the environment)"
	@echo "make test.roles                the server's role can change no definition"
	@echo "make psql                      psql in the database, as the reader"

# the image: ProvToolbox's own Dockerfile, the server of the catalogue's crate, with Graphviz for the drawings
image:
	@test -n "$(PROVTOOLBOX_SRC)" || { echo "image: PROVTOOLBOX_SRC is not set (the root of ProvToolbox's source)"; exit 1; }
	@test -f "$(PROVTOOLBOX_SRC)/modules-rust/Dockerfile.catalogue" || { echo "image: no modules-rust/Dockerfile.catalogue in $(PROVTOOLBOX_SRC)"; exit 1; }
	@test -f "$(CATALOGUE_CRATE)/Cargo.toml" || { echo "image: CATALOGUE_CRATE is not the crate of a catalogue (no Cargo.toml in '$(CATALOGUE_CRATE)')"; exit 1; }
	docker build -f "$(PROVTOOLBOX_SRC)/modules-rust/Dockerfile.catalogue" --build-context catalogue="$(CATALOGUE_CRATE)" \
	    --build-arg CRATE="`sed -n 's/^name = "\(.*\)"/\1/p' "$(CATALOGUE_CRATE)/Cargo.toml" | head -1`" -t $(STORE_IMAGE) "$(PROVTOOLBOX_SRC)"

# the image of the explanation service: ProvToolbox's module, built there and installed (mvn install), its libraries and a copy of the lexicon
explainer.image:
	@test -f "$(PROVTOOLBOX_SRC)/modules-explanations/explanation-service/image.sh" || { echo "explainer.image: no modules-explanations/explanation-service in PROVTOOLBOX_SRC ('$(PROVTOOLBOX_SRC)')"; exit 1; }
	"$(PROVTOOLBOX_SRC)/modules-explanations/explanation-service/image.sh" $(EXPLAINER_IMAGE)

# the catalogue out of the template library's jar; then the deployment's own SQL and readings, copied beside it, so
# that what a container reads is in this folder and nowhere else
catalogue:
	$(MVN) -q generate-resources
	@rm -rf $(CATALOGUE_DIR) $(READINGS_DIR) $(EXPLAINER_DIR); mkdir -p $(CATALOGUE_DIR)/extra $(READINGS_DIR) $(EXPLAINER_DIR)
	@sql="`find target/template-library -name '$(CATALOGUE_NAME).sql' | head -1`"; json="`find target/template-library -name '$(CATALOGUE_NAME).catalogue.json' | head -1`"; \
	 test -n "$$sql" || { echo "catalogue: no $(CATALOGUE_NAME).sql in the template library"; exit 1; }; \
	 test -n "$$json" || { echo "catalogue: no $(CATALOGUE_NAME).catalogue.json in the template library: it was not compiled by a ProvToolbox that writes the descriptor"; exit 1; }; \
	 cp "$$sql" $(CATALOGUE_DIR)/catalogue.sql; cp "$$json" $(CATALOGUE_DIR)/catalogue.json
	@if [ "$(CATALOGUE_EXTRA_SQL)" != none ]; then \
	   test -f "target/template-library/$(CATALOGUE_EXTRA_SQL)" || { echo "catalogue: no $(CATALOGUE_EXTRA_SQL) in the template library"; exit 1; }; \
	   cp "target/template-library/$(CATALOGUE_EXTRA_SQL)" "$(CATALOGUE_DIR)/extra/00-`basename $(CATALOGUE_EXTRA_SQL)`"; fi
	@n=10; list="$(STORE_EXTRA_SQL)"; IFS=:; for f in $$list; do \
	   test -f "$$f" || { echo "catalogue: no file $$f (STORE_EXTRA_SQL)"; exit 1; }; \
	   cp "$$f" "$(CATALOGUE_DIR)/extra/$$n-`basename $$f`"; n=`expr $$n + 10`; done
	@dirs=""; list="$(STORE_READINGS)"; IFS=:; for d in $$list; do test -d "$$d" || { echo "catalogue: no directory $$d (STORE_READINGS)"; exit 1; }; dirs="$$d:$$dirs"; done; \
	 for d in $$dirs; do [ -z "$$d" ] || find "$$d" -maxdepth 1 -name '*.sql' -exec cp {} $(READINGS_DIR)/ \; ; done
	@cp target/explainer/$(TEMPLATE_LIBRARY)-*.jar $(EXPLAINER_DIR)/
	@list="$(EXPLAINER_JARS)"; IFS=:; for f in $$list; do test -f "$$f" || { echo "catalogue: no file $$f (EXPLAINER_JARS)"; exit 1; }; cp "$$f" $(EXPLAINER_DIR)/; done
	@test -z "$(EXPLAINER_KNOWN)" || cp "$(EXPLAINER_KNOWN)" $(EXPLAINER_DIR)/known.json
	@chmod -R a+rX $(EXPLAINER_DIR)
	@echo "catalogue: `python3 -c "import json;print(len(json.load(open('$(CATALOGUE_DIR)/catalogue.json'))['templates']))"` templates, `ls $(CATALOGUE_DIR)/extra | wc -l | tr -d ' '` further SQL files, `ls $(READINGS_DIR) | wc -l | tr -d ' '` readings"

# the page: what it loads out of the jars (make catalogue has unpacked them), then forms.html. The folder is emptied, never
# made again: a container that runs has that very folder
SITE=docker.conf/pages/site
pages:
	@test -d target/page-libraries/META-INF/resources/webjars && test -f $(CATALOGUE_DIR)/catalogue.json || { echo "pages: make catalogue first"; exit 1; }
	@page="`find "$(PROVTOOLBOX_SRC)/modules-tools/prov-template-archetype/src/main" -name forms.html 2>/dev/null | head -1`"; \
	 test -n "$$page" || { echo "pages: no forms.html in PROVTOOLBOX_SRC ('$(PROVTOOLBOX_SRC)')"; exit 1; }; \
	 mkdir -p $(SITE); rm -rf $(SITE)/*; mkdir -p $(SITE)/webjars; \
	 cp -R target/page-libraries/META-INF/resources/webjars/. target/template-library/META-INF/resources/webjars/. $(SITE)/webjars/; \
	 python3 src/main/py/pages.py $(SITE) "$$page" \
	     service.context=$(STORE_CONTEXT) the.template.library=$(TEMPLATE_LIBRARY) the.template.sublibrary=$(TEMPLATE_SUB_LIBRARY) \
	     "pom.form.dashboard.title=$(PAGES_TITLE)" "pom.templates.button.label=$(PAGES_BUTTON)" pom.nlg.xplan.strategy=$(if $(filter template,$(EXPLANATION_PLANS)),template-based,default) \
	     pom.the.icon.svg.library=template-icons.svg logger.constructor=$(CATALOGUE_PACKAGE).client.logger.Logger

env:
	@# (an archetype cannot carry a file of that name; .env and its passwords must not be committed)
	@if [ -f gitignore ] && [ ! -e .gitignore ]; then mv gitignore .gitignore; fi
	@if [ -f $(ENV_FILE) ]; then echo "env: $(ENV_FILE) is there, left as it is"; else \
	   umask 077; { for v in POSTGRES_PASSWORD STORE_DB_OWNER_PASS STORE_DB_SERVER_PASS STORE_DB_READER_PASS; do \
	     printf '%s=%s\n' $$v "`LC_ALL=C tr -dc 'A-Za-z0-9' < /dev/urandom | head -c 32`"; done; } > $(ENV_FILE); \
	   $(if $(filter environment command line,$(origin STORE_ACCESS)),echo "STORE_ACCESS=$(STORE_ACCESS)" >> $(ENV_FILE);) \
	   echo "env: $(ENV_FILE) written, with passwords drawn at random; access: $(STORE_ACCESS)$(if $(SECURED), (name the issuer there: docker.conf/env.example))"; fi

config.check:
	@test -f $(ENV_FILE) || { echo "config.check: no $(ENV_FILE) (make env)"; exit 1; }
	@dir="$${STORE_DATA_DIR:-`sed -n 's/^STORE_DATA_DIR=//p' $(ENV_FILE) 2>/dev/null | tail -1`}"; dir="$${dir:-./deploy}"; case "$$dir" in /*) ;; *) dir="$(abspath docker.conf)/$${dir#./}" ;; esac; \
	 other="`docker ps -aq --filter label=com.docker.compose.service=store-db 2>/dev/null | xargs docker inspect --format '{{index .Config.Labels "com.docker.compose.project"}}{{range .Mounts}}|{{.Source}}{{end}}' 2>/dev/null \
	   | awk -F"|" -v dir="$$dir/store-db" '$$1 != "$(STORE_PROJECT)" { for (i = 2; i <= NF; i++) if ($$i == dir) print $$1 }' | sort -u | paste -sd ' ' -`"; \
	 test -z "$$other" || { echo "config.check: the data in $$dir is that of the project $$other, not of $(STORE_PROJECT): two databases on the same files damage them (say STORE_PROJECT=$$other, or give another STORE_DATA_DIR)"; exit 1; }
	@test -f $(CATALOGUE_DIR)/catalogue.json || { echo "config.check: no catalogue (make catalogue)"; exit 1; }
	@test -z "$(WITH_PAGES)" || test -f $(SITE)/forms.html || { echo "config.check: no page (make pages, or PAGES=no)"; exit 1; }
	@test -n "$(filter signin token open,$(STORE_ACCESS))" || { echo "config.check: STORE_ACCESS is signin, token or open, not '$(STORE_ACCESS)'"; exit 1; }
	@test -z "$(filter-out viewer compare,$(PROFILE_LIST))" || { echo "config.check: no profile $(filter-out viewer compare,$(PROFILE_LIST)) (a store that checks who asks: STORE_ACCESS=signin, the default, or token)"; exit 1; }
	@test -z "$(PROFILE_LIST)" || test -n "$(STORE_JAVA_IMAGE)" || { echo "config.check: the profiles viewer and compare need the image of the Java service of this catalogue (STORE_JAVA_IMAGE; README.md)"; exit 1; }
	@test -z "$(WITH_EXPLAINER)" || test "$(EXPLANATION_LIBRARIES)" != none || { echo "config.check: EXPLAINER is yes, and store.mk names no library of plans (EXPLANATION_LIBRARIES)"; exit 1; }
	@test -n "$(SECURED)" || ! grep -qE '^PROVSTORE_(BEARER|SIGNIN|ISSUER)[A-Z_]*=.' $(ENV_FILE) || { echo "config.check: STORE_ACCESS is open, but $(ENV_FILE) says who may ask (PROVSTORE_BEARER_…, PROVSTORE_SIGNIN_…): one or the other"; exit 1; }
	@test -z "$(SIGNIN)" || { client="$(or $(PROVSTORE_SIGNIN_CLIENT),$(call setting,PROVSTORE_SIGNIN_CLIENT,))"; clients="$(or $(PROVSTORE_BEARER_CLIENTS),$(call setting,PROVSTORE_BEARER_CLIENTS,))"; issuer="$(or $(PROVSTORE_BEARER_ISSUER),$(call setting,PROVSTORE_BEARER_ISSUER,))"; \
	   test -n "$$client" && test -n "$$issuer" || { echo "config.check: people sign in to this store: name the issuer and its client in $(ENV_FILE) (PROVSTORE_BEARER_ISSUER, PROVSTORE_SIGNIN_CLIENT; docker.conf/env.example), or say STORE_ACCESS=token or open"; exit 1; }; \
	   case ",$$clients," in *",$$client,"*) ;; *) echo "config.check: $$client, by which people sign in, is not one of PROVSTORE_BEARER_CLIENTS: everyone would be refused"; exit 1 ;; esac; }
	@test -z "$(WITH_PAGES)" || test "$(STORE_PATH_PREFIX)" = "$(STORE_CONTEXT)/provapi" || { echo "config.check: the page asks the store under $(STORE_CONTEXT)/provapi, and STORE_PATH_PREFIX is '$(STORE_PATH_PREFIX)' (PAGES=no, or leave it out)"; exit 1; }
	@test -z "$(SECURED)" || test -z "$(filter viewer compare,$(PROFILE_LIST))" || { echo "config.check: the profiles viewer and compare run the Java service without security: not beside a secured store (README.md)"; exit 1; }
	@test -z "$(ISSUER_CA)" || test -n "$(SECURED)" || { echo "config.check: STORE_ISSUER_CA says whom to trust for the keys of an issuer, but no issuer is named (PROVSTORE_BEARER_ISSUER)"; exit 1; }
	@$(COMPOSE) $(ALL_PROFILES) config -q && echo "config.check: the compose file is valid (project $(STORE_PROJECT), port $(STORE_PORT), image $(STORE_IMAGE)$(comma) access $(STORE_ACCESS)$(if $(SECURED),$(if $(ISSUER_CA),$(comma) a private authority trusted for the keys)))"

# the database, the catalogue and the further SQL, without the server: the two jobs run and end
install: config.check
	$(COMPOSE) up -d store-db
	$(COMPOSE) run --rm store-install
	$(COMPOSE) run --rm --no-deps store-sql

docker.up: config.check
	$(COMPOSE) up -d
	@WITH_EXPLAINER=$(WITH_EXPLAINER) bash src/test/sh/wait-store.sh http://127.0.0.1:$(STORE_PORT)$(STORE_PATH_PREFIX)

docker.ps:
	$(COMPOSE_ANY) $(ALL_PROFILES) ps -a

docker.logs:
	$(COMPOSE_ANY) $(ALL_PROFILES) logs --tail=200

docker.stop:
	$(COMPOSE_ANY) $(ALL_PROFILES) stop

# the containers removed; the data stays in STORE_DATA_DIR
docker.down:
	$(COMPOSE_ANY) $(ALL_PROFILES) down --remove-orphans

# the containers and the data of this project's databases
docker.destroy:
	$(COMPOSE_ANY) $(ALL_PROFILES) down --remove-orphans -v
	@dir="`sed -n 's/^STORE_DATA_DIR=//p' $(ENV_FILE) 2>/dev/null | tail -1`"; dir="$${dir:-./deploy}"; \
	 case "$$dir" in /*) ;; *) dir="docker.conf/$$dir" ;; esac; \
	 for d in store-db store-java-db; do [ ! -d "$$dir/$$d" ] || { rm -rf "$$dir/$$d" && echo "docker.destroy: $$dir/$$d deleted"; }; done

test.store:
	@$(SCRIPT_ENV) bash src/test/sh/test-store.sh

test.roles:
	@$(SCRIPT_ENV) bash src/test/sh/test-roles.sh

psql:
	@$(COMPOSE_ANY) exec -e PGPASSWORD="`sed -n 's/^STORE_DB_READER_PASS=//p' $(ENV_FILE)`" store-db psql -U store_reader -d $(STORE_DB_NAME)

.PHONY: help image explainer.image catalogue pages env config.check install docker.up docker.ps docker.logs docker.stop docker.down docker.destroy test.store test.roles psql
