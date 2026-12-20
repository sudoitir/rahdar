import { ApiError } from '../../kernel/api/request.ts';

/**
 * Whether the error is Kafka refusing the account something a page reads: the ACL read, or any call the broker answers
 * as not authorized. Its detail names the access it needs, so the page shows the permission state, not a failure.
 */
export function isKafkaAclRefusal(error: unknown): error is ApiError {
  return (
    error instanceof ApiError &&
    (error.type.endsWith('/kafka-acl-refused') ||
      error.type.endsWith('/broker-not-authorized') ||
      error.brokerErrorKind === 'NOT_AUTHORIZED')
  );
}
