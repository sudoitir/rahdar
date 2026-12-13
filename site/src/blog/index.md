---
layout: doc
title: Blog
seoTitle: "Rahdar blog: running Kafka, RabbitMQ and Artemis"
description: Engineering notes on running Apache Kafka, RabbitMQ and ActiveMQ Artemis in production, from the people who build Rahdar.
outline: false
---

<script setup>
import { data } from './posts.data.ts'
const posts = data.filter((p) => p.locale === 'en')
</script>

# Blog

How Rahdar is built, and why it behaves the way it does. A post is published when one is worth reading, so there is no schedule. Follow it with the [Atom feed](/blog/feed.xml).

<ol class="blog-list">
  <li v-for="post in posts" :key="post.url">
    <time :datetime="post.date">{{ post.date }}</time>
    <a :href="post.url">{{ post.title }}</a>
    <p>{{ post.description }}</p>
  </li>
</ol>
