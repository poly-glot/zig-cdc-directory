# What runs where

![cdc.junaid.guru: the directory application on Google Cloud, MySQL and the Kubernetes cluster on Oracle Cloud, what Rebuild does and how a push is deployed](../diagrams/cloud.svg)

## The parts

Firebase Hosting holds the address `cdc.junaid.guru` and passes every request to the directory application on
Cloud Run, both on Google Cloud. MySQL is a managed database on Oracle Cloud and is the source of truth. The
zig-cdc connector and Elasticsearch run on a Kubernetes cluster (OKE), also on Oracle Cloud.

The application reads and writes MySQL. It reads Elasticsearch to search and never writes a document there. The
connector receives every change to a link or a category from MySQL and writes the documents to Elasticsearch.

The application also runs on the cluster, as `cdc-oci.junaid.guru`, on the same MySQL and Elasticsearch. It sleeps
there when nobody uses it. The diagram shows `cdc.junaid.guru` only. [Moving to the cluster](move-to-oke.md) says how
that address follows.

## What the Rebuild button does

1. A visitor presses Rebuild in the admin.
2. The application asks the cluster to restart the connector, with a note to start over.
3. As the connector starts, the search index is emptied and the saved position is forgotten.
4. The connector copies every row from MySQL again, then goes back to following changes.

The note is a value in the config map `zig-cdc-rebuild`, the restart is the deletion of the pod `zig-cdc-0`, and the
pod's init container does the emptying. [Rebuilding in the cloud](../README.md#rebuilding-in-the-cloud) has the detail.

On the cluster, the application may only leave that note, restart that one pod and read its log.

On 1 January 2027 the connector's copy of 3,042,245 links and 632,470 categories took 702 s on these services, in
one measured run. A rebuild does the same copy. No rebuild from the button has been timed there.

## Deployment

A push to `main` runs GitHub Actions, which deploys the application and Hosting, and applies the connector and the
second copy of the application to the cluster. See [How it is deployed](../README.md#how-it-is-deployed).
