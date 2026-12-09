terraform {
  required_version = "= 1.14.3"

  required_providers {
    oci = {
      source  = "oracle/oci"
      version = "= 9.3.0"
    }
  }
}

provider "oci" {
  tenancy_ocid     = var.tenancy_ocid
  user_ocid        = var.user_ocid
  fingerprint      = var.api_key_fingerprint
  private_key_path = var.api_private_key_path
  region           = var.region
}
