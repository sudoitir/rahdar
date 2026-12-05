---
layout: doc
title: Blog
description: Notes from the people who build Rahdar, an open-source operations console for Apache Kafka, RabbitMQ and Apache ActiveMQ Artemis.
outline: false
---

<script setup>
import { data as posts } from './posts.data.ts'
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
