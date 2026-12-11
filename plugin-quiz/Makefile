IMAGE ?= ghcr.io/dwspurpleteam/quiz
override TAG := $(shell git rev-parse HEAD)
PLATFORM ?= linux/amd64
DOCKERFILE ?= Dockerfile

.PHONY: image-build image-push
image-build:
	docker buildx build --platform $(PLATFORM) --load -t $(IMAGE):$(TAG) -f $(DOCKERFILE) .
image-push:
	docker push $(IMAGE):$(TAG)
