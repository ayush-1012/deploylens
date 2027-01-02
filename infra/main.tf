terraform {
  required_version = ">= 1.10"
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 6.0" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }
  # State holds secrets. Keep it in a private, encrypted bucket:
  #   terraform init -backend-config="bucket=<your-state-bucket>" -backend-config="region=<region>"
  backend "s3" {
    key          = "deploylens/terraform.tfstate"
    encrypt      = true
    use_lockfile = true
  }
}

provider "aws" {
  region = var.region
  default_tags { tags = { Project = "deploylens" } }
}

data "aws_caller_identity" "me" {}
data "aws_availability_zones" "available" { state = "available" }

locals {
  name = "deploylens"
  azs  = slice(data.aws_availability_zones.available.names, 0, 2)
}
