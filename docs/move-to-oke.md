# Moving the application from Cloud Run to the cluster

| Phase | What | State on 2 January 2027 |
|---|---|---|
| 1 | The application runs on the cluster as `cdc-oci.junaid.guru`, beside Cloud Run | Prepared, not deployed |
| 2 | `cdc.junaid.guru` points at the cluster | Open |
| 3 | Cloud Run, Firebase Hosting and what belongs to them are removed | Open |

Both copies write to the same database. Either one can put the demo data back, and the rebuild limit is shared,
because it is kept in the config map `zig-cdc-rebuild`.

## Phase 1: first deploy

1. Create the namespace and the two secrets ([commands](../README.md#on-the-kubernetes-cluster)).
2. Merge. `cdc-oci.junaid.guru` needs no DNS record: `*.junaid.guru` already points at the cluster.
3. The first run of `deploy-web` fails at "Wait for the rollout", because GitHub makes a new package private. Make
   `zig-cdc-directory` public under the packages of `poly-glot`, then run the failed job again.
4. Check `https://cdc-oci.junaid.guru`: the home page, a hybrid search, the admin, and a second visit after ten idle
   minutes. Time that one. It is the first measurement on the real processor.

Phase 2 waits for: a first page under 55 s with both asleep, and a rebuild from the admin that ends with matching
checksums.

## Phase 2: DNS

| Fact | Value |
|---|---|
| DNS of `junaid.guru` | Cloudflare, records kept by hand, not in Terraform |
| `cdc.junaid.guru` today | CNAME `cdc-directory.web.app`, TTL 300, not proxied |
| `cdc.junaid.guru` afterwards | CNAME `cloud.junaid.guru`, TTL 300, not proxied |
| Certificate | Let's Encrypt over HTTP on port 80, requested by Traefik when the Ingress appears |

The certificate can only be issued once the name points at the cluster, so DNS comes first. Until it is there,
visitors who already have the new address get a certificate error that they cannot skip, because Firebase Hosting
sent them `strict-transport-security` for a year. Keep the time between steps 2 and 3 to seconds.

1. The Ingress `cdc-directory` for `cdc.junaid.guru` is in `k8s/oke/web/ingress.yaml`, a copy of
   `cdc-directory-oci`. It is applied at step 3, the moment of the DNS change. An attempt before the DNS change fails,
   and Let's Encrypt allows five failures an hour.
2. Change the record in Cloudflare. Wait until `dig +short cdc.junaid.guru @ruth.ns.cloudflare.com` answers
   `cloud.junaid.guru.`
3. From that branch: `kubectl apply -k k8s/oke/web`. It uses the image `main`, the last one deployed.
4. Verify:
   - `curl -sSI https://cdc.junaid.guru/robots.txt` answers 200 without a `x-served-by` header, which only Hosting
     sends
   - `echo | openssl s_client -connect cdc.junaid.guru:443 -servername cdc.junaid.guru | openssl x509 -noout -issuer -dates`
     names Let's Encrypt
   - the home page, a search and the admin in a browser, and `cdc-oci.junaid.guru` still works
5. Merge the branch. Update the diagram, `docs/architecture.md` and "Running in the cloud" in the README.

If no certificate has come after two minutes, read `kubectl -n kube-system logs deploy/traefik`.

**Rollback:** set the CNAME back to `cdc-directory.web.app`. Everyone is back on Cloud Run within five minutes, and no
data has to move. This works until phase 3. Firebase cannot renew its certificate while the name points elsewhere, so
start phase 3 or roll back within a few weeks.

## Phase 3: removing the Google side

Wait until the Cloud Run request log has been empty for a week.

**This repository**, first, so that no push deploys to a service that is gone:

- the job `deploy-app` and `AR_REPO`, `GCP_PROJECT_ID`, `GCP_REGION` and `SERVICE` in `.github/workflows/cd.yml`
- `firebase.json`, `.firebaserc` and `deploy/hosting`
- `KUBERNETES_TOKEN` in `ConnectorPod`, and in `k8s/oke/rebuild.yaml` the service account `cdc-directory`, its token
  secret and its role binding. Keep the role and the config map. `kubectl apply` removes nothing, so delete the three
  from the namespace `zig-cdc` by name
- the repository secrets `WIF_PROVIDER` and `GCP_SA_EMAIL`

**firebase-cloud**, `terraform/`:

| Remove | Keep |
|---|---|
| `cdc_directory_cloud_run`, `cdc_directory_hosting`, the custom domain and `oke-ca.pem` | `cdc_directory_db` and its line in `apps/mysql-catalog.tf` |
| `cdc_directory_kubernetes_token`, with its access rule and its block in `imports.tf` | `cdc_directory_identity`, which the line in the catalog refers to |
| `cdc-directory` in `apps/deploy-access.tf`, and the outputs for the URL, the custom domain and its DNS | `cdc_directory_es_api_key`: it is the copy of the key that can be read back |

> **Never remove `cdc-directory` from `apps/mysql-catalog.tf`.** `terraform/06-mysql-apps` in personal-cloud creates a
> database and a user for each name in it. Without the line its next run plans to destroy the database `directory`
> and its user, and neither has `prevent_destroy`.

Read the plan before the merge. It may destroy the service, the Hosting site, the domain and the token secret, and
nothing with `db`, `mysql` or `catalog` in its name.

**By hand, last:** the images `cdc-directory` in Artifact Registry. They are the way back, so delete them only when
everything above has run for a week.
