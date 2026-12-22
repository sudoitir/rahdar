/**
 * The names `scripts/lib/estate.sh` gives the clusters and accounts of a demo or QA stack, for the scripts that look
 * them up in the browser or the API. The same environment variables replace them.
 */
const named = (variable: string, name: string) => process.env[variable] || name;

export const CLUSTERS = {
  artemis: named('ARTEMIS_NAME', 'eu-west-artemis'),
  kafka: named('KAFKA_NAME', 'us-east-kafka'),
  rabbitmq: named('RABBITMQ_NAME', 'ap-south-rabbitmq'),
  activemq: named('ACTIVEMQ_NAME', 'eu-north-activemq'),
  activemqNetwork: named('ACTIVEMQ_NETWORK_NAME', 'us-west-activemq'),
  kafka21: named('KAFKA21_NAME', 'eu-south-kafka'),
  kafkaAcl: named('KAFKA_ACL_NAME', 'us-central-kafka'),
};

export const ACCOUNTS = {
  reader: named('READER_USER', 'elena.rossi'),
  oneCluster: named('ONE_CLUSTER_USER', 'marco.silva'),
  approver: named('APPROVER_USER', 'priya.raman'),
  requester: named('REQUESTER_USER', 'jonas.weber'),
};
