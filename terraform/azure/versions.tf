terraform {
  required_version = "= 1.14.3"

  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "= 5.16.0"
    }
  }

  # Configure this backend after creating a private state container out of band.
  # Azure Blob leases provide state locking; never commit the state or access keys.
  backend "azurerm" {}
}

provider "azurerm" {
  subscription_id                 = var.subscription_id
  resource_provider_registrations = "none"
  features {}
}
