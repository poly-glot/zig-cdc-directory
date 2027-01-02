# Moving the application from Cloud Run to the cluster

| Phase | What | State on 2 January 2027 |
|---|---|---|
| 1 | The application runs on the cluster as `cdc-oci.junaid.guru` | Done |
| 2 | `cdc.junaid.guru` points at the cluster | Done |
| 3 | Cloud Run, Firebase Hosting and what belongs to them are removed | Done in this repository, open in `firebase-cloud` and by hand |

| Fact | Value |
|---|---|
| DNS of `junaid.guru` | Cloudflare, records kept by hand, not in Terraform |
| `cdc.junaid.guru` | CNAME `cloud.junaid.guru`, TTL 300, not proxied |
| Certificate | Let's Encrypt over HTTP on port 80, requested by Traefik. If none comes, read `kubectl -n kube-system logs deploy/traefik` |

## Still to do in firebase-cloud

In `terraform/`:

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

## Still to do by hand

The objects that Cloud Run used to reach the Kubernetes API are no longer in `k8s/oke`, and `kubectl apply` removes
nothing. Once the service is gone:

```sh
kubectl -n zig-cdc delete rolebinding cdc-directory
kubectl -n zig-cdc delete secret cdc-directory-token
kubectl -n zig-cdc delete serviceaccount cdc-directory
```

The role `cdc-directory` and the role binding `cdc-directory-web` stay: the application rebuilds the index with them.

Once the workflow without the Google deploy is on `main`:

```sh
gh secret delete WIF_PROVIDER -R poly-glot/zig-cdc-directory
gh secret delete GCP_SA_EMAIL -R poly-glot/zig-cdc-directory
```

Last, the images `cdc-directory` in Artifact Registry. They are the way back, so delete them only when everything above
has run for a week.
