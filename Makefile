# make run      one-command run in Docker (cold cache < 3 min)
# make test     unit + property + golden + concurrency tests (local Maven)
# make test-docker  the same suite inside the pinned JDK image
# make local    build and run without Docker
# make stress   100k bonds x 100k ticks
# make serve    API + UI on http://localhost:8080
# make mutation PIT mutation testing (slow)
# make golden   regenerate QuantLib golden vectors (needs Python + QuantLib==1.44)
IMAGE ?= bondstream:local

.PHONY: run test test-docker local stress serve mutation golden sample clean

run:
	docker build -t $(IMAGE) .
	docker run --rm -v "$(CURDIR)/results:/app/results" $(IMAGE) run

test:
	mvn -B verify

test-docker:
	docker build --target test -t bondstream:test .

local:
	mvn -B -q package -DskipTests
	java -XX:+UseParallelGC -jar target/bondstream.jar run --data data/sample --out results

stress:
	docker build -t $(IMAGE) .
	docker run --rm -v "$(CURDIR)/results:/app/results" $(IMAGE) stress

serve:
	docker build -t $(IMAGE) .
	docker run --rm -p 8080:8080 $(IMAGE) serve

mutation:
	mvn -B -Pmutation test-compile org.pitest:pitest-maven:mutationCoverage

golden:
	python -m pip install -r tools/golden/requirements.txt
	python tools/golden/generate_quantlib_golden.py tests/resources/golden

sample:
	python tools/sample/make_sample_data.py data/sample

clean:
	mvn -B -q clean
	rm -rf results
